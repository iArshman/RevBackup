package com.revbackup.core.daemon

import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInstaller
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import com.revbackup.core.security.RevSecurityGuards
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private fun RevDaemonBinderFastOps.isSocketFileDescriptor(fd: java.io.FileDescriptor): Boolean =
    runCatching { isSocketFdMode(android.system.Os.fstat(fd).st_mode) }.getOrDefault(false)

private fun RevDaemonBinderFastOps.wrapFileBridgeOutputStream(pfd: ParcelFileDescriptor): java.io.OutputStream? {
    return runCatching {
        val cls = Class.forName("android.os.FileBridge\$FileBridgeOutputStream")
        runCatching {
            cls.getDeclaredConstructor(ParcelFileDescriptor::class.java)
                .apply { isAccessible = true }
                .newInstance(pfd) as? java.io.OutputStream
        }.getOrNull() ?: runCatching {
            val inner = cls.getDeclaredConstructor(java.io.FileDescriptor::class.java)
                .apply { isAccessible = true }
                .newInstance(pfd.fileDescriptor) as? java.io.OutputStream ?: return@runCatching null
            object : java.io.FilterOutputStream(inner) {
                override fun write(b: ByteArray, off: Int, len: Int) = inner.write(b, off, len)
                override fun close() {
                    try {
                        inner.close()
                    } finally {
                        runCatching { pfd.close() }
                    }
                }
            }
        }.getOrNull()
    }.getOrNull()
}

internal fun computeBinderInstallFlags(
    baseFlags: Int,
    allowDowngrade: Boolean,
    grantRuntimePermissions: Boolean,
    sdkInt: Int,
    strictInstallerCaller: Boolean
): Int {
    var flags = baseFlags or 0x00000002 // INSTALL_REPLACE_EXISTING
    if (strictInstallerCaller) {
        // Non-root/non-shell callers (such as com.android.vending UID proxy) trigger SecurityException
        // in AOSP PackageInstallerService.createSessionInternal() if INSTALL_ALLOW_TEST,
        // INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK, INSTALL_ALLOW_DOWNGRADE, or
        // INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS are set.
        return flags
    }
    flags = flags or 0x00000004 // INSTALL_ALLOW_TEST
    if (allowDowngrade) {
        flags = flags or 0x00000080 // INSTALL_ALLOW_DOWNGRADE
        flags = flags or 0x00100000 // INSTALL_REQUEST_DOWNGRADE
    }
    if (grantRuntimePermissions) {
        flags = flags or 0x00000100 // INSTALL_GRANT_ALL_REQUESTED_PERMISSIONS
    }
    if (sdkInt >= 34) {
        flags = flags or 0x01000000 // INSTALL_BYPASS_LOW_TARGET_SDK_BLOCK
    }
    return flags
}

private fun formatBinderDiagError(stage: String, err: Throwable): String {
    val cause = (err as? java.lang.reflect.InvocationTargetException)?.targetException ?: err
    return "$stage failed (${cause.javaClass.simpleName}: ${cause.message ?: "no detail"})"
}

internal fun RevDaemonBinderFastOps.installApksViaBinderFastImpl(
    packageName: String,
    apkFiles: List<File>,
    installerPackage: String,
    userId: Int,
    allowDowngrade: Boolean,
    grantRuntimePermissions: Boolean,
    timingsOut: MutableMap<String, Long>? = null,
    strictInstallerCaller: Boolean = false,
    diagnosticOut: StringBuilder? = null
): Pair<Boolean, String>? {
    fun noteDiag(msg: String) {
        diagnosticOut?.let {
            if (it.isNotEmpty()) it.append("; ")
            it.append(msg)
        }
    }

    if (apkFiles.isEmpty()) return false to "No APK files supplied"
    val orderedApks = sortApkFilesBaseFirst(apkFiles)
    for (apk in orderedApks) {
        if (!apk.exists() || !apk.isFile || !apk.canRead() || apk.length() <= 0L) {
            return false to "APK file missing, unreadable, or empty: ${apk.name}"
        }
    }
    val installerSvc = getPackageInstallerService() ?: run {
        noteDiag("getPackageInstallerService() returned null (uid=${Process.myUid()})")
        return null
    }
    val totalSize = orderedApks.sumOf { it.length() }
    val createStartNs = System.nanoTime()

    // Build SessionParams with standard pm install-create flags
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setSize(totalSize)
        if (packageName.isNotBlank()) setAppPackageName(packageName)
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching { setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
            runCatching { setInstallReason(4) } // PackageManager.INSTALL_REASON_USER
        }
        if (Build.VERSION.SDK_INT >= 33 && installerPackage == InstallSourceVerifier.PLAY_STORE_PACKAGE) {
            runCatching { setPackageSource(2) } // PackageInstaller.PACKAGE_SOURCE_STORE
        }
        if (Build.VERSION.SDK_INT >= 34 && installerPackage.isNotBlank() && RevSecurityGuards.isValidPackageName(installerPackage)) {
            runCatching { setInstallerPackageName(installerPackage) }
        }
    }
    // Apply hidden installFlags (root/shell gets full privileged flags; strict installer UID gets only INSTALL_REPLACE_EXISTING)
    val flagsApplied = runCatching {
        val field = PackageInstaller.SessionParams::class.java.getDeclaredField("installFlags")
        field.isAccessible = true
        val flags = computeBinderInstallFlags(
            baseFlags = field.getInt(params),
            allowDowngrade = allowDowngrade,
            grantRuntimePermissions = grantRuntimePermissions,
            sdkInt = Build.VERSION.SDK_INT,
            strictInstallerCaller = strictInstallerCaller
        )
        field.setInt(params, flags)
        true
    }.getOrElse { err ->
        noteDiag(formatBinderDiagError("installFlags", err))
        false
    }
    if (!flagsApplied && !strictInstallerCaller) return null

    val hasValidTargetInstaller =
        installerPackage.isNotBlank() && RevSecurityGuards.isValidPackageName(installerPackage)
    val preferredInstaller = if (hasValidTargetInstaller) installerPackage else "com.android.shell"
    // Under ADB Shizuku (uid 2000), createSession's callingPackage argument MUST belong to uid 2000 ("com.android.shell"),
    // while SessionParams.setInstallerPackageName(installerPackage) on Android 14+ sets the target install source.
    val initialSessionCaller = if (Process.myUid() == 2000) "com.android.shell" else preferredInstaller

    fun invokeCreateSession(installerPkg: String): Int? = runCatching {
        val cls = installerSvc.javaClass
        val m4 = cls.methods.firstOrNull {
            it.name == "createSession" &&
                it.parameterTypes.size == 4 &&
                it.parameterTypes[0] == PackageInstaller.SessionParams::class.java &&
                it.parameterTypes[1] == String::class.java &&
                it.parameterTypes[2] == String::class.java &&
                it.parameterTypes[3] == Int::class.javaPrimitiveType
        }
        if (m4 != null) {
            return@runCatching (m4.invoke(installerSvc, params, installerPkg, null, userId) as? Int)
        }
        val m3 = cls.methods.firstOrNull {
            it.name == "createSession" &&
                it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == PackageInstaller.SessionParams::class.java &&
                it.parameterTypes[1] == String::class.java &&
                it.parameterTypes[2] == Int::class.javaPrimitiveType
        }
        if (m3 != null) {
            return@runCatching (m3.invoke(installerSvc, params, installerPkg, userId) as? Int)
        }
        noteDiag("No matching IPackageInstaller.createSession overload found")
        null
    }.getOrElse { err ->
        noteDiag(formatBinderDiagError("createSession($installerPkg, uid=${Process.myUid()}, user=$userId)", err))
        null
    }

    var usedFallbackShellInstaller = (initialSessionCaller == "com.android.shell" && preferredInstaller != "com.android.shell")
    val sessionId = invokeCreateSession(initialSessionCaller) ?: run {
        if (strictInstallerCaller) return@run null
        var retryId: Int? = null
        if (initialSessionCaller != "com.android.shell") {
            usedFallbackShellInstaller = true
            retryId = invokeCreateSession("com.android.shell")
        }
        // On Android 14+ de-Googled / MicroG ROMs where Play Store is absent, SessionParams.setInstallerPackageName
        // can cause createSession to reject the unknown target installer package; clear and retry cleanly.
        if (retryId == null && Build.VERSION.SDK_INT >= 34 && hasValidTargetInstaller) {
            runCatching { params.setInstallerPackageName(null) }
            usedFallbackShellInstaller = true
            retryId = invokeCreateSession("com.android.shell")
        }
        retryId
    } ?: return null

    fun abandonQuietly() {
        runCatching {
            installerSvc.javaClass.getMethod("abandonSession", Int::class.javaPrimitiveType)
                .invoke(installerSvc, sessionId)
        }
    }

    // Open session and stream every APK using PackageInstaller.Session (respecting FileBridge when enabled)
    val session = runCatching {
        installerSvc.javaClass.getMethod("openSession", Int::class.javaPrimitiveType)
            .invoke(installerSvc, sessionId)
    }.getOrElse { err ->
        noteDiag(formatBinderDiagError("openSession($sessionId)", err))
        null
    }
    if (session == null) {
        abandonQuietly()
        return null
    }

    val piSession: PackageInstaller.Session? = runCatching {
        val iSessionCls = Class.forName("android.content.pm.IPackageInstallerSession")
        PackageInstaller.Session::class.java
            .getDeclaredConstructor(iSessionCls)
            .apply { isAccessible = true }
            .newInstance(session)
    }.getOrNull()

    fun closeSessionQuietly() {
        if (piSession != null) {
            runCatching { piSession.close() }
        } else {
            runCatching { session.javaClass.getMethod("close").invoke(session) }
        }
    }

    val openWriteMethod = if (piSession == null) {
        runCatching {
            session.javaClass.getMethod(
                "openWrite",
                String::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType
            )
        }.getOrNull()
    } else null
    if (piSession == null && openWriteMethod == null) {
        closeSessionQuietly()
        abandonQuietly()
        return null
    }

    timingsOut?.put("session_create", (System.nanoTime() - createStartNs) / 1_000_000L)
    val writeStartNs = System.nanoTime()
    var writtenBytes = 0L
    val copyBuf = ByteArray(256 * 1024)
    for ((idx, apk) in orderedApks.withIndex()) {
        val stageName = resolveSessionStageName(idx, apk)
        val writeOk = runCatching {
            var fileBytes = 0L
            if (piSession != null) {
                piSession.openWrite(stageName, 0L, apk.length()).use { out ->
                    FileInputStream(apk).use { inp ->
                        while (true) {
                            val n = inp.read(copyBuf)
                            if (n < 0) break
                            if (n == 0) continue
                            out.write(copyBuf, 0, n)
                            fileBytes += n
                        }
                    }
                    out.flush()
                    piSession.fsync(out)
                }
            } else {
                val pfd = openWriteMethod!!.invoke(session, stageName, 0L, apk.length()) as? ParcelFileDescriptor
                    ?: return@runCatching false
                val isSock = isSocketFileDescriptor(pfd.fileDescriptor)
                val fbStream = if (isSock) wrapFileBridgeOutputStream(pfd) else null
                val disposition = classifyOpenWriteDisposition(
                    hasPlatformSession = false,
                    isSocketFd = isSock,
                    hasFileBridgeStream = fbStream != null
                )
                val outStream: java.io.OutputStream = when (disposition) {
                    RevDaemonBinderFastOps.OpenWriteDisposition.FILE_BRIDGE_STREAM -> fbStream!!
                    RevDaemonBinderFastOps.OpenWriteDisposition.RAW_FD_STREAM -> ParcelFileDescriptor.AutoCloseOutputStream(pfd)
                    else -> {
                        runCatching { pfd.close() }
                        return@runCatching false
                    }
                }
                outStream.use { out ->
                    FileInputStream(apk).use { inp ->
                        while (true) {
                            val n = inp.read(copyBuf)
                            if (n < 0) break
                            if (n == 0) continue
                            out.write(copyBuf, 0, n)
                            fileBytes += n
                        }
                    }
                    out.flush()
                    if (!isSock) {
                        runCatching { pfd.fileDescriptor.sync() }
                    }
                }
            }
            writtenBytes += fileBytes
            // A short read (e.g. FUSE-backed /sdcard path read by a shell/root uid) would otherwise commit a
            // truncated file and surface as INSTALL_PARSE_FAILED_NOT_APK. Bail out so the caller can fall back.
            fileBytes == apk.length()
        }.getOrElse { err ->
            noteDiag(formatBinderDiagError("write($stageName)", err))
            false
        }
        if (!writeOk) {
            if (diagnosticOut != null && diagnosticOut.isEmpty()) {
                noteDiag("write($stageName) short write or unsupported FD")
            }
            closeSessionQuietly()
            abandonQuietly()
            return null
        }
    }
    timingsOut?.put("session_write", (System.nanoTime() - writeStartNs) / 1_000_000L)
    timingsOut?.put("bytes", writtenBytes)

    // Build synchronous IntentSender backed by an in-process IIntentSender Binder
    val latch = CountDownLatch(1)
    val resultHolder = AtomicReference<Pair<Int, String>?>(null)
    val iIntentSenderBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString("android.content.IIntentSender")
                return true
            }
            if (code == FIRST_CALL_TRANSACTION) {
                runCatching {
                    data.enforceInterface("android.content.IIntentSender")
                    data.readInt() // resultCode
                    if (data.readInt() != 0) {
                        val intent = Intent.CREATOR.createFromParcel(data)
                        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
                        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                        resultHolder.set(status to msg)
                    }
                }
                latch.countDown()
                return true
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    val intentSender: IntentSender = runCatching {
        // Prefer Parcel.writeStrongBinder + IntentSender.readIntentSenderOrNullFromParcel
        val parcel = Parcel.obtain()
        try {
            parcel.writeStrongBinder(iIntentSenderBinder)
            parcel.setDataPosition(0)
            IntentSender.readIntentSenderOrNullFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }.getOrNull() ?: runCatching {
        val iisCls = Class.forName("android.content.IIntentSender")
        val stubCls = Class.forName("android.content.IIntentSender\$Stub")
        val iisProxy = stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, iIntentSenderBinder)
        runCatching {
            IntentSender::class.java.getDeclaredConstructor(iisCls).apply { isAccessible = true }.newInstance(iisProxy)
        }.getOrElse {
            IntentSender::class.java.getDeclaredConstructor(IBinder::class.java).apply { isAccessible = true }.newInstance(iIntentSenderBinder)
        }
    }.getOrNull() ?: run {
        closeSessionQuietly()
        abandonQuietly()
        return null
    }

    val commitStartNs = System.nanoTime()
    val committed = runCatching {
        if (piSession != null) {
            piSession.commit(intentSender)
        } else {
            val m2 = session.javaClass.methods.firstOrNull {
                it.name == "commit" &&
                    it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == IntentSender::class.java &&
                    it.parameterTypes[1] == Boolean::class.javaPrimitiveType
            }
            if (m2 != null) {
                m2.invoke(session, intentSender, false)
            } else {
                session.javaClass.getMethod("commit", IntentSender::class.java).invoke(session, intentSender)
            }
        }
        true
    }.getOrElse { err ->
        noteDiag(formatBinderDiagError("commit($sessionId)", err))
        false
    }
    closeSessionQuietly()
    if (!committed) {
        abandonQuietly()
        return null
    }

    val received = runCatching { latch.await(180, TimeUnit.SECONDS) }.getOrDefault(false)
    timingsOut?.put("session_commit", (System.nanoTime() - commitStartNs) / 1_000_000L)
    if (!received) {
        abandonQuietly()
        return false to "PackageInstaller commit timed out after 180s"
    }
    val (status, msg) = resultHolder.get() ?: run {
        noteDiag("IntentSender callback arrived without status extra")
        return null
    }
    if (status == PackageInstaller.STATUS_SUCCESS) {
        if (usedFallbackShellInstaller && preferredInstaller.isNotBlank()) {
            runCatching { setInstallerPackageNameFast(packageName, preferredInstaller) }
        }
        return true to "Success"
    }
    return false to com.revbackup.core.installer.PackageInstallerErrorMapper.map(status, msg)
}
