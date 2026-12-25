package com.revbackup.core.daemon

import android.app.AppOpsManager
import android.os.Build
import com.revbackup.core.security.RevSecurityGuards

internal fun RevDaemonBinderFastOps.getAppOpsForPackageFastImpl(packageName: String, userId: Int = 0): Pair<String, String>? {
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return null
    val uid = resolvePackageUidFast(packageName, userId)
    if (uid <= 0) return null
    val svc = getAppOpsService() ?: return null

    fun opCodeToName(opCode: Int): String? = runCatching {
        val m = cachedOpToName ?: runCatching {
            AppOpsManager::class.java.getMethod("opToName", Int::class.javaPrimitiveType)
        }.getOrElse {
            AppOpsManager::class.java.getMethod("opToPublicName", Int::class.javaPrimitiveType)
        }.also { cachedOpToName = it }
        (m.invoke(null, opCode) as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun formatPackageOpsList(listObj: Any?): String {
        val pkgOpsList = listObj as? List<*> ?: return ""
        if (pkgOpsList.isEmpty()) return ""
        val sb = StringBuilder()
        for (pkgOps in pkgOpsList) {
            if (pkgOps == null) continue
            val ops = runCatching { pkgOps.javaClass.getMethod("getOps").invoke(pkgOps) as? List<*> }.getOrNull() ?: continue
            for (entry in ops) {
                if (entry == null) continue
                val modeInt = runCatching { entry.javaClass.getMethod("getMode").invoke(entry) as? Int }.getOrNull() ?: continue
                val modeStr = when (modeInt) {
                    AppOpsManager.MODE_ALLOWED -> "allow"
                    AppOpsManager.MODE_IGNORED -> "ignore"
                    AppOpsManager.MODE_ERRORED -> "deny"
                    4 -> "foreground"
                    else -> continue // skip MODE_DEFAULT
                }
                val opCode = runCatching { entry.javaClass.getMethod("getOp").invoke(entry) as? Int }.getOrNull() ?: -1
                val opName = if (opCode >= 0) opCodeToName(opCode) else null
                val finalName = opName ?: runCatching {
                    entry.javaClass.getMethod("getOpStr").invoke(entry) as? String
                }.getOrNull()?.substringAfterLast('.')?.uppercase()
                if (!finalName.isNullOrBlank()) {
                    sb.append(finalName).append(": ").append(modeStr).append('\n')
                }
            }
        }
        return sb.toString()
    }

    return runCatching {
        val mPkg = cachedAppOpsGetForPkg ?: svc.javaClass.getMethod(
            "getOpsForPackage",
            Int::class.javaPrimitiveType,
            String::class.java,
            IntArray::class.java
        ).also { cachedAppOpsGetForPkg = it }
        val pkgRaw = mPkg.invoke(svc, uid, packageName, null)
        val pkgText = formatPackageOpsList(pkgRaw)

        val uidText = runCatching {
            val mUid = cachedAppOpsGetUidOps ?: svc.javaClass.getMethod(
                "getUidOps",
                Int::class.javaPrimitiveType,
                IntArray::class.java
            ).also { cachedAppOpsGetUidOps = it }
            formatPackageOpsList(mUid.invoke(svc, uid, null))
        }.getOrDefault("")
        pkgText to uidText
    }.getOrNull()
}

internal fun RevDaemonBinderFastOps.grantRuntimePermissionFastImpl(packageName: String, permission: String, userId: Int = 0): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName)) return false
    // Android 11+ moved grantRuntimePermission onto IPermissionManager ("permissionmgr")
    val viaPermMgr = runCatching {
        val pmgr = getPermissionManager() ?: return@runCatching false
        val m = cachedPermMgrGrant ?: pmgr.javaClass.methods.firstOrNull {
            it.name == "grantRuntimePermission" &&
                it.parameterTypes.size in 3..4 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == String::class.java
        }?.also { cachedPermMgrGrant = it } ?: return@runCatching false
        if (m.parameterTypes.size == 3 && m.parameterTypes[2] == Int::class.javaPrimitiveType) {
            m.invoke(pmgr, packageName, permission, userId)
            true
        } else if (m.parameterTypes.size == 4 && m.parameterTypes[3] == Int::class.javaPrimitiveType) {
            // Android 14+ (packageName, permissionName, persistentDeviceId="default:0", userId)
            m.invoke(pmgr, packageName, permission, "default:0", userId)
            true
        } else {
            false
        }
    }.getOrDefault(false)
    if (viaPermMgr) return true

    return runCatching {
        val pm = getPackageManager() ?: return false
        val m = cachedPmGrantPerm ?: pm.javaClass.getMethod(
            "grantRuntimePermission",
            String::class.java,
            String::class.java,
            Int::class.javaPrimitiveType
        ).also { cachedPmGrantPerm = it }
        m.invoke(pm, packageName, permission, userId)
        true
    }.getOrDefault(false)
}

internal fun RevDaemonBinderFastOps.revokeRuntimePermissionFastImpl(packageName: String, permission: String, userId: Int = 0): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName)) return false
    val viaPermMgr = runCatching {
        val pmgr = getPermissionManager() ?: return@runCatching false
        val m = cachedPermMgrRevoke ?: pmgr.javaClass.methods.firstOrNull {
            it.name == "revokeRuntimePermission" &&
                it.parameterTypes.size in 3..5 &&
                it.parameterTypes[0] == String::class.java &&
                it.parameterTypes[1] == String::class.java
        }?.also { cachedPermMgrRevoke = it } ?: return@runCatching false
        when (m.parameterTypes.size) {
            3 -> {
                m.invoke(pmgr, packageName, permission, userId)
                true
            }
            4 -> {
                if (m.parameterTypes[2] == Int::class.javaPrimitiveType) {
                    m.invoke(pmgr, packageName, permission, userId, null)
                } else {
                    m.invoke(pmgr, packageName, permission, "default:0", userId)
                }
                true
            }
            5 -> {
                m.invoke(pmgr, packageName, permission, "default:0", userId, null)
                true
            }
            else -> false
        }
    }.getOrDefault(false)
    if (viaPermMgr) return true

    return runCatching {
        val pm = getPackageManager() ?: return false
        val m = cachedPmRevokePerm ?: pm.javaClass.getMethod(
            "revokeRuntimePermission",
            String::class.java,
            String::class.java,
            Int::class.javaPrimitiveType
        ).also { cachedPmRevokePerm = it }
        m.invoke(pm, packageName, permission, userId)
        true
    }.getOrDefault(false)
}

private fun RevDaemonBinderFastOps.getAppOpNameMap(): Map<String, Int> {
    cachedAppOpNameMap?.let { return it }
    val map = HashMap<String, Int>(256)
    map["ACCESS_RESTRICTED_SETTINGS"] = OP_ACCESS_RESTRICTED_SETTINGS
    map["access_restricted_settings"] = OP_ACCESS_RESTRICTED_SETTINGS
    runCatching {
        val cls = AppOpsManager::class.java
        fun indexStringArray(fieldName: String) {
            runCatching {
                val f = cls.getDeclaredField(fieldName).apply { isAccessible = true }
                val arr = f.get(null) as? Array<*> ?: return
                for (i in arr.indices) {
                    val name = (arr[i] as? String)?.trim() ?: continue
                    if (name.isEmpty()) continue
                    map.putIfAbsent(name, i)
                    val upper = name.uppercase()
                    map.putIfAbsent(upper, i)
                    map.putIfAbsent(name.lowercase(), i)
                    val normalized = upper.replace(':', '_')
                    map.putIfAbsent(normalized, i)
                    val afterColon = upper.substringAfter(':', "")
                    if (afterColon.isNotEmpty()) map.putIfAbsent(afterColon, i)
                }
            }
        }
        indexStringArray("sOpNames")
        indexStringArray("sOpToString")
        runCatching {
            for (f in cls.declaredFields) {
                val n = f.name
                if (n.startsWith("OP_") && f.type == Int::class.javaPrimitiveType) {
                    runCatching {
                        f.isAccessible = true
                        val code = f.getInt(null)
                        if (code >= 0) {
                            val short = n.removePrefix("OP_")
                            map.putIfAbsent(short, code)
                            map.putIfAbsent(short.lowercase(), code)
                        }
                    }
                }
            }
        }
    }
    return map.also { cachedAppOpNameMap = it }
}

internal fun RevDaemonBinderFastOps.resolveAppOpCodeImpl(op: String): Int {
    val trimmed = op.trim()
    if (trimmed.isEmpty()) return -1
    trimmed.toIntOrNull()?.let { return it }
    val table = getAppOpNameMap()
    val upper = trimmed.uppercase()
    table[trimmed]?.let { return it }
    table[upper]?.let { return it }
    table[trimmed.lowercase()]?.let { return it }
    if (upper.startsWith("OP_")) {
        table[upper.removePrefix("OP_")]?.let { return it }
    }
    if (upper.startsWith("ANDROID:")) {
        table[upper.removePrefix("ANDROID:")]?.let { return it }
        table[upper.replace(':', '_')]?.let { return it }
    }
    if (trimmed.equals("ACCESS_RESTRICTED_SETTINGS", ignoreCase = true)) {
        return OP_ACCESS_RESTRICTED_SETTINGS
    }
    return runCatching {
        val m = cachedStrOpToOp ?: AppOpsManager::class.java
            .getMethod("strOpToOp", String::class.java)
            .also { cachedStrOpToOp = it }
        val candidates = listOf(trimmed, trimmed.lowercase(), "android:${trimmed.lowercase()}")
        for (c in candidates) {
            val res = runCatching { m.invoke(null, c) as? Int }.getOrNull()
            if (res != null && res >= 0) return res
        }
        -1
    }.getOrDefault(-1)
}

internal fun RevDaemonBinderFastOps.setAppOpModeFastImpl(packageName: String, op: String, mode: String, userId: Int = 0, uidModeOnly: Boolean = false): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName)) return false
    val uid = resolvePackageUidFast(packageName, userId)
    if (uid <= 0) return false
    return setAppOpModeWithUidFast(packageName, uid, op, mode, uidModeOnly)
}

internal fun RevDaemonBinderFastOps.setAppOpModeWithUidFastImpl(
    packageName: String,
    uid: Int,
    op: String,
    mode: String,
    uidModeOnly: Boolean = false
): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName) || uid <= 0) return false
    val modeInt = appOpModeToInt(mode)
    if (modeInt < 0) return false
    val opCode = resolveAppOpCode(op)
    if (opCode < 0) return false
    return setAppOpCodeFast(packageName, uid, opCode, modeInt, uidModeOnly)
}

internal fun RevDaemonBinderFastOps.setAppOpCodeFast(packageName: String, uid: Int, opCode: Int, modeInt: Int, uidModeOnly: Boolean = false): Boolean {
    val svc = getAppOpsService() ?: return false
    var modeApplied = false
    if (!uidModeOnly && !cachedAppOpsSetModeFailed) {
        modeApplied = runCatching {
            val setMode = cachedAppOpsSetMode ?: svc.javaClass.getMethod(
                "setMode",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
                Int::class.javaPrimitiveType
            ).also { cachedAppOpsSetMode = it }
            setMode.invoke(svc, opCode, uid, packageName, modeInt)
            true
        }.onFailure { err ->
            if (err is NoSuchMethodException) cachedAppOpsSetModeFailed = true
        }.getOrDefault(false)
    }
    val uidApplied = runCatching {
        val setUidMode = cachedAppOpsSetUidMode ?: svc.javaClass.getMethod(
            "setUidMode",
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        ).also { cachedAppOpsSetUidMode = it }
        setUidMode.invoke(svc, opCode, uid, modeInt)
        true
    }.getOrDefault(false)
    return if (uidModeOnly) uidApplied else (modeApplied || uidApplied)
}

internal fun RevDaemonBinderFastOps.ensureSmsPermissionAllowlistedImpl(packageName: String, userId: Int = 0): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
    val uid = resolvePackageUidFast(packageName, userId).let { fastUid ->
        if (fastUid > 0) fastUid else RevDaemonSystemOps.queryPackageState(packageName, userId).optInt("uid", -1)
    }
    var anyApplied = false

    // 1. Allowlist Android 13+ Restricted Settings (ECM) first
    if (Build.VERSION.SDK_INT >= 33) {
        val ecmOk = if (uid > 0) {
            setAppOpCodeFast(packageName, uid, OP_ACCESS_RESTRICTED_SETTINGS, AppOpsManager.MODE_ALLOWED)
        } else false
        if (!ecmOk) {
            val r = RevDaemonSystemOps.runFixedProcess(
                listOf("appops", "set", "--user", userId.toString(), packageName, "ACCESS_RESTRICTED_SETTINGS", "allow"),
                6
            )
            if (r.first == 0) anyApplied = true
        } else {
            anyApplied = true
        }
    }

    // 2. Grant SMS & CallLog runtime permissions
    for (perm in smsAndCallLogPermissions) {
        if (grantRuntimePermissionFast(packageName, perm, userId)) {
            anyApplied = true
        } else {
            val r = RevDaemonSystemOps.runFixedProcess(
                listOf("pm", "grant", "--user", userId.toString(), packageName, perm),
                6
            )
            if (r.first == 0) anyApplied = true
        }
    }

    // 3. Set SMS & CallLog AppOps (especially WRITE_SMS & WRITE_CALL_LOG, both pkg + uid modes) to allow
    var writeSmsApplied = false
    for (op in smsAndCallLogAppOps) {
        val opCode = resolveAppOpCode(op)
        val pkgFastOk = if (uid > 0 && opCode >= 0) {
            setAppOpCodeFast(packageName, uid, opCode, AppOpsManager.MODE_ALLOWED, uidModeOnly = false)
        } else false
        val pkgShellOk = if (!pkgFastOk) {
            RevDaemonSystemOps.runFixedProcess(
                listOf("appops", "set", "--user", userId.toString(), packageName, op, "allow"),
                6
            ).first == 0
        } else false
        val needsUidMode = op == "WRITE_SMS" || op == "WRITE_CALL_LOG"
        val uidModeOk = if (needsUidMode) {
            val uFastOk = if (uid > 0 && opCode >= 0) {
                setAppOpCodeFast(packageName, uid, opCode, AppOpsManager.MODE_ALLOWED, uidModeOnly = true)
            } else false
            if (uFastOk) true else {
                RevDaemonSystemOps.runFixedProcess(
                    listOf("cmd", "appops", "set", "--user", userId.toString(), "--uid", packageName, op, "allow"),
                    6
                ).first == 0
            }
        } else true
        val opOk = pkgFastOk || pkgShellOk || uidModeOk
        if (opOk) anyApplied = true
        if (op == "WRITE_SMS" && (pkgFastOk || pkgShellOk || uidModeOk)) {
            writeSmsApplied = true
        }
    }
    // 4. Android 15+ READ_RESTRICTED_MESSAGES (--uid mode)
    // Ensures OTP & restricted SMS rows are not silently hidden by TelephonyProvider.
    if (Build.VERSION.SDK_INT >= 35) {
        val rrmCode = resolveAppOpCode("READ_RESTRICTED_MESSAGES")
        val rrmFastOk = if (uid > 0 && rrmCode >= 0) {
            setAppOpCodeFast(packageName, uid, rrmCode, AppOpsManager.MODE_ALLOWED, uidModeOnly = true)
        } else false
        if (rrmFastOk) {
            anyApplied = true
        } else {
            val r = RevDaemonSystemOps.runFixedProcess(
                listOf("cmd", "appops", "set", "--user", userId.toString(), "--uid", packageName, "READ_RESTRICTED_MESSAGES", "allow"),
                6
            )
            if (r.first == 0) anyApplied = true
        }
    }
    return writeSmsApplied || anyApplied
}
