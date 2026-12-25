package com.revbackup.core.daemon

import android.net.wifi.WifiConfiguration
import android.os.Build
import android.os.Bundle
import android.os.Process
import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.model.WifiNetworkEntry
import com.revbackup.core.phonedata.WifiConfigStoreXmlParser
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal fun RevDaemonSystemOps.backupSystemPhoneDataImpl(
    category: String,
    outArchivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    if (category !in ALLOWED_PHONE_CATEGORIES) {
        return JSONObject().put("ok", false).put("code", "ERR_INVALID_CATEGORY").put("message", "Unsupported category: $category")
    }
    if (!RevSecurityGuards.isAllowedWritePath(outArchivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Invalid output archive path")
    }
    val isRoot = Process.myUid() == 0
    if (category == "wifi" && !isRoot) {
        // Shizuku (uid 2000): read saved Wi-Fi networks via IWifiManager.getPrivilegedConfiguredNetworks
        return backupShizukuWifiNetworks(outArchivePath, passphrase, callback)
    }
    val srcDir = resolvePhoneCategoryDir(category)
        ?: if (category == "wifi") {
            return backupShizukuWifiNetworks(outArchivePath, passphrase, callback)
        } else {
            return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("message", "Source directory not found for $category")
        }
    return runCatching {
        val outFile = File(outArchivePath)
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = listOf(RevArchiveEngine.TreeSource(srcDir, category, excludeCache = true)),
            outArchiveFile = outFile,
            passphrase = passphrase,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "packing-$category", item, done, total) }
            }
        )
        if (stats.entriesProcessed <= 0) {
            outFile.delete()
            return@runCatching JSONObject()
                .put("ok", false)
                .put("code", "ERR_EMPTY")
                .put("message", "No readable files found in ${srcDir.absolutePath}")
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("source_dir", srcDir.absolutePath)
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_PACK").put("message", err.message ?: "Pack failed")
    }
}

internal fun RevDaemonSystemOps.restoreSystemPhoneDataImpl(
    category: String,
    archivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    if (category !in ALLOWED_PHONE_CATEGORIES) {
        return JSONObject().put("ok", false).put("code", "ERR_INVALID_CATEGORY").put("message", "Unsupported category: $category")
    }
    if (!RevSecurityGuards.isAllowedReadPath(archivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Invalid archive path")
    }
    val isRoot = Process.myUid() == 0
    if (category == "wifi" && !isRoot) {
        return restoreShizukuWifiNetworks(archivePath, passphrase, callback)
    }
    val targetDir = resolvePhoneCategoryDir(category, forRestore = true)
        ?: return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("message", "Target directory not found for $category")
    return runCatching {
        val (targetUid, targetGid) = when (category) {
            "wifi" -> 1000 to 1000      // AID_SYSTEM
            "bluetooth" -> 1002 to 1002 // AID_BLUETOOTH
            "rcs" -> {
                val u = queryPackageState("com.google.android.apps.messaging", 0).optInt("uid", -1)
                u to u
            }
            else -> -1 to -1
        }
        if (!targetDir.exists()) {
            targetDir.mkdirs()
            if (targetUid > 0) {
                runCatching { android.system.Os.chown(targetDir.absolutePath, targetUid, targetGid) }
            }
        }
        if (category == "rcs") {
            runCatching {
                runFixedProcess(listOf("am", "force-stop", "com.google.android.apps.messaging"), 5)
                Thread.sleep(250L)
            }
        }
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = File(archivePath),
            targets = listOf(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = category,
                    targetDir = targetDir,
                    targetUid = targetUid,
                    targetGid = targetGid,
                    restoreSelinux = true,
                    requireExplicitOwnership = false
                )
            ),
            passphrase = passphrase,
            cleanRestore = (category == "rcs"),
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "restoring-$category", item, done, total) }
            }
        )
        val shizukuJsonInTarget = File(targetDir, "wifi_networks.json")
        val parsedFromJson = if (category == "wifi" && shizukuJsonInTarget.exists()) {
            val list = parseWifiEntriesJson(runCatching { shizukuJsonInTarget.readText() }.getOrDefault(""))
            runCatching { shizukuJsonInTarget.delete() }
            list
        } else emptyList()

        if (targetUid > 0) {
            RevPosixFs.chownRecursive(targetDir, targetUid, targetGid)
        }
        RevPosixFs.restoreconRecursive(targetDir)
        if (category == "rcs") {
            runCatching {
                runFixedProcess(listOf("am", "force-stop", "com.google.android.apps.messaging"), 5)
            }
        }
        var wifiFallbackAdded = 0
        var wifiEnterpriseCount = 0
        var allConfigsVisible = true
        if (category == "wifi") {
            runCatching {
                runFixedProcess(listOf("cmd", "wifi", "set-wifi-enabled", "disabled"), 5)
                Thread.sleep(600L)
                runFixedProcess(listOf("cmd", "wifi", "set-wifi-enabled", "enabled"), 5)
                Thread.sleep(800L)
            }
            val configFile = File(targetDir, "WifiConfigStore.xml")
            val parsed = when {
                parsedFromJson.isNotEmpty() -> parsedFromJson
                configFile.exists() -> WifiConfigStoreXmlParser.parse(
                    runCatching { configFile.readText() }.getOrDefault("")
                )
                else -> emptyList()
            }
            wifiEnterpriseCount = parsed.count { it.isEnterprise }
            val applyStats = submitAndWaitWifiNetworks(parsed)
            wifiFallbackAdded = applyStats.first
            allConfigsVisible = applyStats.second
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("wifiFallbackAdded", wifiFallbackAdded)
            .put("wifiEnterpriseCount", wifiEnterpriseCount)
            .put("allConfigsVisible", allConfigsVisible)
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_UNPACK").put("message", err.message ?: "Restore failed")
    }
}

internal fun RevDaemonSystemOps.setDefaultSmsRoleHolderImpl(packageName: String, userId: Int = 0): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
    val (code, _) = runFixedProcess(
        listOf("cmd", "role", "add-role-holder", "--user", userId.toString(), "android.app.role.SMS", packageName),
        8
    )
    return code == 0
}

internal fun RevDaemonSystemOps.exportSystemWallpapersToDirImpl(userId: Int, destDir: String, callerUid: Int): JSONObject {
    if (userId < 0 || userId > 9999) {
        return JSONObject().put("ok", false).put("code", "ERR_BAD_USER")
    }
    val outRoot = File(destDir).apply { mkdirs() }
    val userWallDir = File("/data/system/users/$userId")
    var copied = 0
    var hasHome = false
    var hasLock = false
    val homeSrc = listOf(File(userWallDir, "wallpaper_orig"), File(userWallDir, "wallpaper"))
        .firstOrNull { it.isFile && it.length() > 0L }
    if (homeSrc != null) {
        val homeDst = File(outRoot, "home_wallpaper.png")
        if (runCatching {
                homeSrc.copyTo(homeDst, overwrite = true)
                android.system.Os.chmod(homeDst.absolutePath, 384) // 0600
                if (callerUid > 0) android.system.Os.chown(homeDst.absolutePath, callerUid, callerUid)
                true
            }.getOrDefault(false) && homeDst.length() > 0L
        ) {
            copied++
            hasHome = true
        }
    }
    val lockSrc = listOf(File(userWallDir, "wallpaper_lock_orig"), File(userWallDir, "wallpaper_lock"))
        .firstOrNull { it.isFile && it.length() > 0L }
    if (lockSrc != null) {
        val lockDst = File(outRoot, "lock_wallpaper.png")
        if (runCatching {
                lockSrc.copyTo(lockDst, overwrite = true)
                android.system.Os.chmod(lockDst.absolutePath, 384) // 0600
                if (callerUid > 0) android.system.Os.chown(lockDst.absolutePath, callerUid, callerUid)
                true
            }.getOrDefault(false) && lockDst.length() > 0L
        ) {
            copied++
            hasLock = true
        }
    }
    return JSONObject()
        .put("ok", copied > 0)
        .put("count", copied)
        .put("hasHome", hasHome)
        .put("hasLock", hasLock)
}

internal fun RevDaemonSystemOps.readPrivilegedWifiNetworksImpl(): JSONObject {
    return runCatching {
        val entries = readDeviceWifiEntries()
        val arr = serializeWifiEntriesJson(entries)
        JSONObject()
            .put("ok", true)
            .put("count", entries.size)
            .put("networks", arr)
    }.getOrElse { err ->
        JSONObject()
            .put("ok", false)
            .put("code", "ERR_WIFI_READ")
            .put("message", err.message ?: "Unable to read privileged Wi-Fi networks")
    }
}

private fun RevDaemonSystemOps.readDeviceWifiEntries(): List<WifiNetworkEntry> {
    if (Process.myUid() == 0) {
        val xmlCandidates = listOf(
            File("/data/misc_ce/0/apexdata/com.android.wifi/WifiConfigStore.xml"),
            File("/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml"),
            File("/data/misc/wifi/WifiConfigStore.xml")
        )
        val xmlFile = xmlCandidates.firstOrNull { it.isFile && it.length() > 0L }
        if (xmlFile != null) {
            val parsed = WifiConfigStoreXmlParser.parse(
                runCatching { xmlFile.readText() }.getOrDefault("")
            )
            if (parsed.isNotEmpty()) return parsed
        }
    }
    val viaBinder = readWifiEntriesViaBinder()
    if (viaBinder.isNotEmpty()) return viaBinder
    return emptyList()
}

@Suppress("DEPRECATION")
private fun RevDaemonSystemOps.readWifiEntriesViaBinder(): List<WifiNetworkEntry> {
    val configs = runCatching {
        val sm = Class.forName("android.os.ServiceManager")
        val binder = sm.getMethod("getService", String::class.java).invoke(null, "wifi") ?: return emptyList()
        val stub = Class.forName("android.net.wifi.IWifiManager\$Stub")
        val service = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
            ?: return emptyList()
        val callerPkg = if (Process.myUid() == 2000) "com.android.shell" else "android"
        val m = service.javaClass.methods.firstOrNull { it.name == "getPrivilegedConfiguredNetworks" }
            ?: service.javaClass.methods.firstOrNull { it.name == "getConfiguredNetworks" }
            ?: return emptyList()
        val rawRes = when (m.parameterTypes.size) {
            1 -> m.invoke(service, callerPkg)
            2 -> {
                val p1: Any? = if (m.parameterTypes[1] == Bundle::class.java) Bundle() else null
                m.invoke(service, callerPkg, p1)
            }
            3 -> {
                val p1: Any? = if (m.parameterTypes[1] == String::class.java) null else Bundle()
                val p2: Any? = if (m.parameterTypes[2] == Bundle::class.java) Bundle() else null
                m.invoke(service, callerPkg, p1, p2)
            }
            else -> return emptyList()
        } ?: return emptyList()
        when (rawRes) {
            is List<*> -> rawRes.filterIsInstance<WifiConfiguration>()
            else -> {
                val getList = rawRes.javaClass.methods.firstOrNull { it.name == "getList" && it.parameterCount == 0 }
                (getList?.invoke(rawRes) as? List<*>)?.filterIsInstance<WifiConfiguration>().orEmpty()
            }
        }
    }.getOrDefault(emptyList())

    return configs.mapNotNull { cfg ->
        val ssid = cfg.SSID?.trim()?.trim('"').orEmpty()
        if (ssid.isBlank()) return@mapNotNull null
        val psk = cfg.preSharedKey?.trim()?.trim('"').orEmpty()
        val isSae = cfg.allowedKeyManagement.get(8) // KeyMgmt.SAE = 8
        val isEap = cfg.allowedKeyManagement.get(2) || cfg.allowedKeyManagement.get(3) || cfg.allowedKeyManagement.get(10)
        val sec = when {
            isEap -> "WPA2/WPA3 Enterprise"
            isSae -> "WPA3 SAE"
            psk.isNotBlank() -> "WPA2/WPA3 PSK"
            else -> "Open"
        }
        WifiNetworkEntry(
            ssid = ssid,
            security = sec,
            preSharedKey = if (psk == "*") "" else psk,
            hidden = cfg.hiddenSSID,
            isEnterprise = isEap
        )
    }.distinctBy { it.ssid }.sortedBy { it.ssid.lowercase(Locale.US) }
}

@Suppress("DEPRECATION")
private fun RevDaemonSystemOps.addWifiNetworkViaBinder(entry: WifiNetworkEntry): Boolean = runCatching {
    if (entry.isEnterprise || entry.ssid.isBlank()) return@runCatching false
    val sm = Class.forName("android.os.ServiceManager")
    val binder = sm.getMethod("getService", String::class.java).invoke(null, "wifi") ?: return@runCatching false
    val stub = Class.forName("android.net.wifi.IWifiManager\$Stub")
    val service = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        ?: return@runCatching false
    val callerPkg = if (Process.myUid() == 2000) "com.android.shell" else "android"
    val cfg = WifiConfiguration().apply {
        SSID = "\"${entry.ssid}\""
        hiddenSSID = entry.hidden
        when {
            entry.security.contains("SAE", ignoreCase = true) && entry.preSharedKey.isNotBlank() -> {
                preSharedKey = "\"${entry.preSharedKey}\""
                allowedKeyManagement.set(8) // KeyMgmt.SAE
            }
            entry.preSharedKey.isNotBlank() -> {
                preSharedKey = "\"${entry.preSharedKey}\""
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
            }
            else -> {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            }
        }
    }
    val privMethod = service.javaClass.methods.firstOrNull {
        it.name == "addOrUpdateNetworkPrivileged" && it.parameterCount == 2
    }
    if (privMethod != null) {
        val res = privMethod.invoke(service, cfg, callerPkg)
        val netId = when (res) {
            is Int -> res
            null -> -1
            else -> runCatching { res.javaClass.getField("networkId").getInt(res) }.getOrDefault(-1)
        }
        if (netId >= 0) return@runCatching true
    }
    val stdMethod = service.javaClass.methods.firstOrNull {
        it.name == "addOrUpdateNetwork" && (it.parameterCount == 2 || it.parameterCount == 3)
    } ?: return@runCatching false
    val netId = when (stdMethod.parameterCount) {
        2 -> (stdMethod.invoke(service, cfg, callerPkg) as? Int) ?: -1
        3 -> (stdMethod.invoke(service, cfg, callerPkg, Bundle()) as? Int) ?: -1
        else -> -1
    }
    netId >= 0
}.getOrDefault(false)

private fun RevDaemonSystemOps.queryConfiguredWifiSsids(): Set<String> {
    val ssids = LinkedHashSet<String>()
    readWifiEntriesViaBinder().forEach { if (it.ssid.isNotBlank()) ssids.add(it.ssid) }
    val (code, out) = runFixedProcess(listOf("cmd", "wifi", "list-networks"), 6)
    if (code == 0 && out.isNotBlank()) {
        out.lineSequence().drop(1).forEach { raw ->
            val trimmed = raw.trim()
            // Format: "<Network Id>   <SSID>   <Security type>"
            val match = Regex("^\\d+\\s+(.+?)\\s{2,}\\S+.*$").find(trimmed)
            val ssid = match?.groupValues?.get(1)?.trim()?.trim('"').orEmpty()
            if (ssid.isNotBlank()) ssids.add(ssid)
        }
    }
    return ssids
}

/**
 * Android 11+ Wi-Fi restore helper + post-restore poller:
 * Submits missing non-enterprise Wi-Fi networks and polls up to 10 times until visible.
 */
private fun RevDaemonSystemOps.submitAndWaitWifiNetworks(networks: List<WifiNetworkEntry>): Pair<Int, Boolean> {
    val restorable = networks.filter { !it.isEnterprise && it.ssid.isNotBlank() }
    if (restorable.isEmpty()) return 0 to true
    var existingSsids = queryConfiguredWifiSsids()
    var added = 0
    for (net in restorable) {
        if (net.ssid in existingSsids) continue
        var ok = addWifiNetworkViaBinder(net)
        if (!ok) {
            val args = mutableListOf("cmd", "wifi", "add-network", net.ssid)
            when {
                net.security.contains("SAE", ignoreCase = true) && net.preSharedKey.isNotBlank() -> {
                    args += listOf("wpa3", net.preSharedKey)
                }
                net.preSharedKey.isNotBlank() -> {
                    args += listOf("wpa2", net.preSharedKey)
                }
                else -> args += "open"
            }
            if (net.hidden) args += "-h"
            ok = runFixedProcess(args, 6).first == 0
        }
        if (ok) added++
    }
    // Poll up to 10 attempts (maxPolls = 10) for WifiService persistence visibility
    val wantedSsids = restorable.map { it.ssid }.toSet()
    var allVisible = false
    for (poll in 0 until 10) {
        existingSsids = queryConfiguredWifiSsids()
        if (existingSsids.containsAll(wantedSsids)) {
            allVisible = true
            break
        }
        runCatching { Thread.sleep(250L) }
    }
    return added to allVisible
}

private fun serializeWifiEntriesJson(entries: List<WifiNetworkEntry>): JSONArray {
    val arr = JSONArray()
    entries.forEach { e ->
        arr.put(
            JSONObject()
                .put("ssid", e.ssid)
                .put("security", e.security)
                .put("psk", e.preSharedKey)
                .put("hidden", e.hidden)
                .put("isEnterprise", e.isEnterprise)
                .put("eapMethod", e.eapMethod)
                .put("phase2Method", e.phase2Method)
                .put("identity", e.identity)
                .put("domainSuffixMatch", e.domainSuffixMatch)
                .put("caCertAlias", e.caCertAlias)
        )
    }
    return arr
}

private fun parseWifiEntriesJson(jsonText: String): List<WifiNetworkEntry> = runCatching {
    if (jsonText.isBlank()) return emptyList()
    val arr = if (jsonText.trimStart().startsWith("[")) {
        JSONArray(jsonText)
    } else {
        JSONObject(jsonText).optJSONArray("networks") ?: JSONArray()
    }
    buildList {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ssid = o.optString("ssid").trim()
            if (ssid.isBlank()) continue
            add(
                WifiNetworkEntry(
                    ssid = ssid,
                    security = o.optString("security", "Open"),
                    preSharedKey = o.optString("psk"),
                    hidden = o.optBoolean("hidden", false),
                    isEnterprise = o.optBoolean("isEnterprise", false),
                    eapMethod = o.optString("eapMethod"),
                    phase2Method = o.optString("phase2Method"),
                    identity = o.optString("identity"),
                    domainSuffixMatch = o.optString("domainSuffixMatch"),
                    caCertAlias = o.optString("caCertAlias")
                )
            )
        }
    }
}.getOrDefault(emptyList())

private fun RevDaemonSystemOps.backupShizukuWifiNetworks(
    outArchivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    val outFile = File(outArchivePath)
    val stageDir = File(outFile.parentFile ?: File("/data/local/tmp"), ".wifi_stage_${System.nanoTime()}").apply { mkdirs() }
    return try {
        val entries = readDeviceWifiEntries()
        if (entries.isEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("code", "ERR_EMPTY")
                .put("message", "No saved Wi-Fi networks returned by privileged WifiManager")
        }
        val jsonFile = File(stageDir, "wifi_networks.json")
        jsonFile.writeText(serializeWifiEntriesJson(entries).toString(2))
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = listOf(RevArchiveEngine.TreeSource(stageDir, "wifi", excludeCache = false)),
            outArchiveFile = outFile,
            passphrase = passphrase,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "packing-wifi", item, done, total) }
            }
        )
        JSONObject()
            .put("ok", true)
            .put("entries", entries.size)
            .put("bytes", stats.bytesProcessed)
            .put("source_dir", "IWifiManager")
    } catch (err: Throwable) {
        outFile.delete()
        JSONObject().put("ok", false).put("code", "ERR_PACK").put("message", err.message ?: "Wi-Fi pack failed")
    } finally {
        runCatching { stageDir.deleteRecursively() }
    }
}

private fun RevDaemonSystemOps.restoreShizukuWifiNetworks(
    archivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    val arcFile = File(archivePath)
    val stageDir = File(arcFile.parentFile ?: File("/data/local/tmp"), ".wifi_unp_${System.nanoTime()}").apply { mkdirs() }
    return try {
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = arcFile,
            targets = listOf(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = "wifi",
                    targetDir = stageDir,
                    targetUid = -1,
                    targetGid = -1,
                    restoreSelinux = false,
                    requireExplicitOwnership = false
                )
            ),
            passphrase = passphrase,
            cleanRestore = false,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "restoring-wifi", item, done, total) }
            }
        )
        val jsonFile = File(stageDir, "wifi_networks.json")
        val xmlFile = File(stageDir, "WifiConfigStore.xml")
        val parsed = when {
            jsonFile.exists() -> parseWifiEntriesJson(runCatching { jsonFile.readText() }.getOrDefault(""))
            xmlFile.exists() -> WifiConfigStoreXmlParser.parse(
                runCatching { xmlFile.readText() }.getOrDefault("")
            )
            else -> emptyList()
        }
        if (parsed.isEmpty()) {
            return JSONObject()
                .put("ok", false)
                .put("code", "ERR_WIFI_EMPTY")
                .put("message", "No Wi-Fi configurations found in backup archive")
        }
        // Android 10 (API 29) has no non-root batch Wi-Fi restore!
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && parsed.size > 1) {
            return JSONObject()
                .put("ok", false)
                .put("code", "ERR_ANDROID_Q_NO_BATCH_WIFI")
                .put("message", "Android 10 does not support batch Wi-Fi restore without root (${parsed.size} networks).")
        }
        val enterpriseCount = parsed.count { it.isEnterprise }
        val (added, allVisible) = submitAndWaitWifiNetworks(parsed)
        JSONObject()
            .put("ok", added > 0 || allVisible)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("wifiFallbackAdded", added)
            .put("wifiEnterpriseCount", enterpriseCount)
            .put("allConfigsVisible", allVisible)
    } catch (err: Throwable) {
        JSONObject().put("ok", false).put("code", "ERR_UNPACK").put("message", err.message ?: "Wi-Fi restore failed")
    } finally {
        runCatching { stageDir.deleteRecursively() }
    }
}

private fun resolvePhoneCategoryDir(category: String, forRestore: Boolean = false): File? = when (category) {
    "wifi" -> {
        val candidates = listOf(
            File("/data/misc_ce/0/apexdata/com.android.wifi"),
            File("/data/misc/apexdata/com.android.wifi"),
            File("/data/misc/wifi")
        )
        candidates.firstOrNull { File(it, "WifiConfigStore.xml").exists() }
            ?: candidates.firstOrNull { it.exists() && it.isDirectory }
    }
    "bluetooth" -> File("/data/misc/bluedroid").takeIf { it.exists() || forRestore }
    "rcs" -> File("/data/user/0/com.google.android.apps.messaging/databases").takeIf { it.exists() || forRestore }
    else -> null
}
