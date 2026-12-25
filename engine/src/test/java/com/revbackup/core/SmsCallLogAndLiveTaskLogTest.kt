package com.revbackup.core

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
import com.revbackup.core.engine.common.RevOperationTracker
import com.revbackup.core.phonedata.RevMessagingCallLogStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmsCallLogAndLiveTaskLogTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private open class StubTelephonyProvider(
        private val bulkInsertBehavior: (Array<out ContentValues>) -> Int = { 0 },
        private val insertBehavior: (Uri, ContentValues?) -> Uri? = { _, _ -> null }
    ) : ContentProvider() {
        val insertedValues = mutableListOf<Pair<Uri, ContentValues?>>()

        override fun onCreate(): Boolean = true
        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor = MatrixCursor(projection ?: arrayOf("address", "date", "type"))

        override fun getType(uri: Uri): String = "vnd.android.cursor.dir/sms"

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            insertedValues += uri to values
            return insertBehavior(uri, values)
        }

        override fun bulkInsert(uri: Uri, values: Array<out ContentValues>): Int {
            return bulkInsertBehavior(values)
        }

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Test
    fun importSmsMessages_fallsBackToPerRowInsertWhenBulkInsertReturnsZero() {
        val provider = StubTelephonyProvider(
            bulkInsertBehavior = { 0 },
            insertBehavior = { uri, _ -> Uri.withAppendedPath(uri, "42") }
        )
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, provider)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = RevMessagingCallLogStore(ctx)
        val arr = JSONArray().put(
            JSONObject()
                .put("address", "+15551234567")
                .put("body", "Hello from backup")
                .put("date", 1766220000000L)
                .put("date_sent", 1766219999000L)
                .put("type", Telephony.Sms.MESSAGE_TYPE_INBOX)
        )

        val (added, skipped) = store.importSmsMessages(arr)
        assertEquals(1, added)
        assertEquals(0, skipped)
        assertEquals(1, provider.insertedValues.size)
    }

    @Test
    fun importSmsMessages_throwsInsteadOfReturningZeroRestoredWhenProviderRejectsAll() {
        val provider = StubTelephonyProvider(
            bulkInsertBehavior = { 0 },
            insertBehavior = { _, _ -> null }
        )
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority!!, provider)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = RevMessagingCallLogStore(ctx)
        val arr = JSONArray().put(
            JSONObject()
                .put("address", "+15550001111")
                .put("body", "Rejected message")
                .put("date", 1766220005000L)
                .put("type", Telephony.Sms.MESSAGE_TYPE_INBOX)
        )

        try {
            store.importSmsMessages(arr)
            fail("Expected ERR_SMS_RESTORE when provider rejects all SMS inserts")
        } catch (e: IllegalStateException) {
            assertTrue("Expected ERR_SMS_RESTORE, got ${e.message}", e.message?.contains("ERR_SMS_RESTORE") == true)
        }
    }

    @Test
    fun importCallLogs_throwsInsteadOfReturningZeroRestoredWhenProviderRejectsAll() {
        val provider = StubTelephonyProvider(
            insertBehavior = { _, _ -> null }
        )
        ShadowContentResolver.registerProviderInternal(CallLog.Calls.CONTENT_URI.authority!!, provider)
        ShadowContentResolver.registerProviderInternal("call_log_shadow", provider)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = RevMessagingCallLogStore(ctx)
        val arr = JSONArray().put(
            JSONObject()
                .put("number", "+15559990000")
                .put("type", CallLog.Calls.INCOMING_TYPE)
                .put("date", 1766220010000L)
                .put("duration", 45L)
        )

        try {
            store.importCallLogs(arr)
            fail("Expected ERR_CALL_LOG_RESTORE when provider rejects all call log inserts")
        } catch (e: IllegalStateException) {
            assertTrue("Expected ERR_CALL_LOG_RESTORE, got ${e.message}", e.message?.contains("ERR_CALL_LOG_RESTORE") == true)
        }
    }

    @Test
    fun importCallLogs_throwsPermissionErrorOnSecurityException() {
        val provider = StubTelephonyProvider(
            insertBehavior = { _, _ -> throw SecurityException("Permission Denial: writing to call log requires WRITE_CALL_LOG") }
        )
        ShadowContentResolver.registerProviderInternal(CallLog.Calls.CONTENT_URI.authority!!, provider)
        ShadowContentResolver.registerProviderInternal("call_log_shadow", provider)

        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = RevMessagingCallLogStore(ctx)
        val arr = JSONArray().put(
            JSONObject()
                .put("number", "+15558887777")
                .put("type", CallLog.Calls.OUTGOING_TYPE)
                .put("date", 1766220020000L)
                .put("duration", 12L)
        )

        try {
            store.importCallLogs(arr)
            fail("Expected ERR_PERMISSION_CALL_LOG on SecurityException")
        } catch (e: IllegalStateException) {
            assertTrue(
                "Expected ERR_PERMISSION_CALL_LOG, got ${e.message}",
                e.message?.contains("ERR_PERMISSION_CALL_LOG") == true
            )
        }
    }

    @Test
    fun operationTracker_recordsChronologicalLiveTaskLogsAndResets() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val tracker = RevOperationTracker(
            EngineEnvironment(
                appContext = ctx,
                stateDir = tempFolder.newFolder("tracker_state"),
                defaultBackupRoot = tempFolder.newFolder("tracker_vault")
            )
        )

        tracker.logTask("TaskService", "Started", category = "app-backup")
        tracker.logTask("AppBackupTask", "Saving app", category = "app-backup")
        tracker.logTask("AppBackupTask", "Apk saved", category = "app-backup")

        val entries = tracker.liveTaskLogs.value
        assertEquals(3, entries.size)
        assertEquals("TaskService", entries[0].tag)
        assertEquals("Started", entries[0].message)
        assertEquals("AppBackupTask", entries[2].tag)
        assertEquals("Apk saved", entries[2].message)

        tracker.resetLiveTaskLogs()
        assertTrue(tracker.liveTaskLogs.value.isEmpty())
    }
}
