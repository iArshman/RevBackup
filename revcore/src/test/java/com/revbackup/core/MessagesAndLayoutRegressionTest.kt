package com.revbackup.core

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CallLog
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.api.ForegroundOperationBridge
import com.revbackup.core.engine.RevLabsToolsEngine
import com.revbackup.core.engine.RevVaultStore
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.CompressionCodec
import com.revbackup.core.phonedata.RevMessagingCallLogStore
import com.revbackup.core.phonedata.RevPhoneDataEngine
import com.revbackup.core.sba.LocalMetadata
import com.revbackup.core.sba.SbaLayoutManager
import com.revbackup.core.sba.SbaLiveEngine
import com.revbackup.core.store.BackupKind
import com.revbackup.core.store.PartStatus
import com.revbackup.core.store.UnifiedBackupPart
import com.revbackup.core.store.UnifiedManifest
import com.revbackup.core.store.UnifiedPhoneDataMeta
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MessagesAndLayoutRegressionTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemorySmsProvider(
        private val initialRows: List<Map<String, Any>> = emptyList()
    ) : ContentProvider() {
        val rows = initialRows.map { it.toMutableMap() }.toMutableList()
        var nextId = 100L

        override fun onCreate(): Boolean = true
        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/sms"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.DATE,
                Telephony.Sms.DATE_SENT,
                Telephony.Sms.TYPE,
                Telephony.Sms.BODY
            )
            val c = MatrixCursor(cols)
            for (r in rows) {
                val vals = cols.map { col -> r[col] }.toTypedArray()
                c.addRow(vals)
            }
            return c
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            if (values != null) {
                val m = mutableMapOf<String, Any>()
                for (k in values.keySet()) {
                    values.get(k)?.let { m[k] = it }
                }
                rows.add(m)
            }
            return Uri.withAppendedPath(uri, (nextId++).toString())
        }

        override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int {
            values.forEach { insert(uri, it) }
            return values.size
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun newStore(
        isDefaultSms: Boolean = false,
        onHandBack: (String?) -> Unit = {}
    ): RevVaultStore {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val stateDir = tempFolder.newFolder("state_${System.nanoTime()}")
        val backupsDir = tempFolder.newFolder("backups_${System.nanoTime()}")
        val env = EngineEnvironment(
            appContext = ctx,
            packageManager = ctx.packageManager,
            stateDir = stateDir,
            installResultReceiverClass = android.content.BroadcastReceiver::class.java,
            installResultActionPrefix = "com.revbackup.test.INSTALL",
            isDefaultSmsApp = { isDefaultSms },
            foregroundBridge = object : ForegroundOperationBridge {
                override fun onHandBackDefaultSmsRole(previousSmsPackage: String?) = onHandBack(previousSmsPackage)
                override fun getPreviousDefaultSmsPackage(): String? = "com.google.android.apps.messaging"
            }
        )
        return RevVaultStore(env).also {
            runBlocking {
                it.writeConfig(it.readConfig().copy(backupsDir = backupsDir.absolutePath, skipSpaceChecks = true))
            }
        }
    }

    @Test
    fun restoreMessages_filtersBySelectedAddressAndTriggersSafeHandBackNotification() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(
            android.Manifest.permission.READ_SMS,
            android.Manifest.permission.SEND_SMS
        )
        val existingRow = mapOf<String, Any>(
            Telephony.Sms.ADDRESS to "+15551110000",
            Telephony.Sms.DATE to 1700000001000L,
            Telephony.Sms.DATE_SENT to 1700000001000L,
            Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
            Telephony.Sms.BODY to "still here"
        )
        val provider = InMemorySmsProvider(listOf(existingRow))
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, provider)

        var handBackNotifiedWith: String? = null
        val store = newStore(isDefaultSms = true, onHandBack = { handBackNotifiedWith = it })
        val phoneEngine = RevPhoneDataEngine(ctx, store)

        val smsDir = store.unifiedStore.allocateBackupDir(BackupKind.PHONE_DATA, "messages")
        val zipFile = File(smsDir, "special.zip")
        val backupSms = JSONArray()
            .put(JSONObject().put("address", "+15551110000").put("body", "still here").put("date", 1700000001000L).put("date_sent", 1700000001000L).put("type", 1))
            .put(JSONObject().put("address", "+15559998888").put("body", "deleted chat").put("date", 1700000002000L).put("date_sent", 1700000002000L).put("type", 1))
            .put(JSONObject().put("address", "+15557776666").put("body", "unselected chat").put("date", 1700000003000L).put("date_sent", 1700000003000L).put("type", 1))
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            zos.putNextEntry(ZipEntry("messages_sms.json"))
            zos.write(backupSms.toString().toByteArray())
            zos.closeEntry()
        }
        store.unifiedStore.commitBackup(
            smsDir,
            UnifiedManifest(
                backupId = smsDir.name,
                ref = smsDir.absolutePath,
                kind = BackupKind.PHONE_DATA,
                scopeId = "messages",
                title = "Phone Data (messages)",
                createdAt = store.nowIso(),
                createdAtMs = System.currentTimeMillis(),
                mode = "full",
                compression = "zip",
                encrypted = false,
                sizeBytes = zipFile.length(),
                parts = listOf(UnifiedBackupPart("messages", zipFile.name, store.sha256Public(zipFile), zipFile.length(), PartStatus.SUCCESS)),
                phoneDataMeta = UnifiedPhoneDataMeta(
                    categories = listOf("messages"),
                    portableJson = true,
                    summary = "3 SMS messages"
                )
            )
        )

        val listed = phoneEngine.listSpecialBackupsLocal().first { it.ref == smsDir.absolutePath }
        assertEquals("3 SMS messages", listed.summary)

        val res = phoneEngine.restoreSpecialWithOutcomes(
            ref = smsDir.absolutePath,
            categories = listOf("messages"),
            passphrase = "",
            onProgress = { _, _, _ -> },
            isRooted = false,
            selectedAddresses = setOf("+1 555-999-8888")
        )
        assertTrue("Restore should succeed: ${res.exceptionOrNull()}", res.isSuccess)
        assertTrue("Expected 1 SMS restored, got: ${res.getOrThrow().summary}", res.getOrThrow().summary.contains("1 SMS restored"))
        assertEquals("com.google.android.apps.messaging", handBackNotifiedWith)
        assertEquals(2, provider.rows.size)
        assertEquals("deleted chat", provider.rows.last()[Telephony.Sms.BODY])
    }

    @Test
    fun backupMessages_withRcsUnavailable_usesMessagesScopeAndSkipsRcsGracefully() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(android.Manifest.permission.READ_SMS)
        val provider = InMemorySmsProvider(
            listOf(
                mapOf(
                    Telephony.Sms.ADDRESS to "+15551234567",
                    Telephony.Sms.DATE to 1700000010000L,
                    Telephony.Sms.DATE_SENT to 1700000010000L,
                    Telephony.Sms.TYPE to 1,
                    Telephony.Sms.BODY to "hello"
                )
            )
        )
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, provider)

        val store = newStore()
        val phoneEngine = RevPhoneDataEngine(ctx, store)
        val res = phoneEngine.backupSpecialLocal(
            categories = listOf("messages", "rcs"),
            passphrase = "",
            includeMms = false,
            isRooted = false,
            onProgress = { _, _, _ -> }
        )
        assertTrue("Backup should succeed: ${res.exceptionOrNull()}", res.isSuccess)
        val rec = res.getOrThrow()
        assertTrue("Expected backup directly inside /messages/, got ${rec.ref}", rec.ref.contains("/messages/") && !rec.ref.contains("/phone_data/"))
        assertTrue("Expected summary to contain SMS count, got ${rec.summary}", rec.summary.contains("1 SMS messages"))
        assertTrue("Expected summary to explain RCS skipped without root, got ${rec.summary}", rec.summary.contains("rcs requires root access"))
    }

    @Test
    fun loadOfflineMessagesFromBackup_doesNotDuplicateWhenBothSmsJsonAndConversationBundlesExist() = runBlocking {
        val store = newStore()
        val tools = RevLabsToolsEngine(store)
        val dir = store.unifiedStore.allocateBackupDir(BackupKind.PHONE_DATA, "messages")
        val zipFile = File(dir, "special.zip")
        val smsArr = JSONArray().put(
            JSONObject()
                .put("address", "+15552223333")
                .put("body", "hi once")
                .put("date", 1700000055000L)
                .put("type", 1)
                .put("thread_id", 7L)
        )
        val convObj = JSONObject()
            .put("id", "7")
            .put("address", "+15552223333")
            .put("smsItemList", smsArr)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
            zos.putNextEntry(ZipEntry("messages_sms.json"))
            zos.write(smsArr.toString().toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("messages_backup/conversations/7.json"))
            zos.write(convObj.toString().toByteArray())
            zos.closeEntry()
        }

        val loaded = tools.loadOfflineMessagesFromBackup(dir.absolutePath).getOrThrow()
        assertEquals(1, loaded.first.size)
        assertEquals(1, loaded.first.first().messageCount)
    }

    @Test
    fun callLogFilter_exportsAndImportsOnlySelectedCalls() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.WRITE_CALL_LOG
        )
        val provider = InMemorySmsProvider()
        ShadowContentResolver.registerProviderInternal(CallLog.Calls.CONTENT_URI.authority!!, provider)
        val store = newMessagingStore(ctx)
        val arr = JSONArray()
            .put(JSONObject().put("number", "+111").put("date", 1700000100000L).put("type", CallLog.Calls.INCOMING_TYPE).put("duration", 10L))
            .put(JSONObject().put("number", "+222").put("date", 1700000200000L).put("type", CallLog.Calls.OUTGOING_TYPE).put("duration", 20L))

        val (added, skipped) = store.importCallLogs(arr, callKeyFilter = setOf("1700000200000|+222|${CallLog.Calls.OUTGOING_TYPE}"))
        assertEquals(1, added)
        assertEquals(0, skipped)
        assertEquals(1, provider.rows.size)
        assertEquals("+222", provider.rows.first()[CallLog.Calls.NUMBER])
    }

    private fun newMessagingStore(ctx: Context): RevMessagingCallLogStore = RevMessagingCallLogStore(ctx)

    @Test
    fun sbaAppBackup_writesUnderAppsFolder_whileLegacyFlatRootStillReadable() = runBlocking {
        val store = newStore()
        val apkFile = File(tempFolder.root, "sample.apk").apply { writeBytes(ByteArray(256) { 0x50 }) }
        val app = AppEntry(
            packageName = "com.example.sba",
            label = "Sample SBA",
            versionName = "1.0",
            versionCode = 1L,
            isSystem = false,
            isSplitApk = false,
            apkSizeBytes = apkFile.length(),
            sourceDir = apkFile.absolutePath
        )

        val res = SbaLiveEngine.backupAppLocalSba(
            store = store,
            app = app,
            request = BackupRequest(
                packageName = app.packageName,
                compression = CompressionCodec.NONE,
                items = setOf(BackupItemType.APK),
                encryptApk = false,
                encryptData = false
            )
        ) { _, _, _ -> }

        assertTrue("SBA backup should succeed: ${res.exceptionOrNull()}", res.isSuccess)
        val rec = res.getOrThrow()
        assertTrue("Expected SBA backup under /apps/${app.packageName}/, got ${rec.ref}", rec.ref.contains("/apps/${app.packageName}/"))

        // Legacy flat directory <root>/<pkg>/<stamp> must still be discovered & eligible as APK fallback
        val legacyDir = SbaLayoutManager.allocateBackupDir(store.backupsRoot, "com.example.legacy", 1700000000000L)
        File(legacyDir, "com.example.legacy.app").writeBytes(ByteArray(64) { 1 })
        SbaLayoutManager.writeMetadataAtomic(
            legacyDir,
            LocalMetadata(packageName = "com.example.legacy", name = "Legacy", versionCode = 1L, versionName = "1.0", dateBackup = 1700000000000L)
        )
        val allApps = store.unifiedStore.listBackups(BackupKind.APP)
        assertTrue(allApps.any { it.scopeId == "com.example.sba" && it.ref.contains("/apps/com.example.sba/") })
        assertTrue(allApps.any { it.scopeId == "com.example.legacy" })
    }
}
