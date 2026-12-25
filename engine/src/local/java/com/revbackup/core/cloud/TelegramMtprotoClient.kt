package com.revbackup.core.cloud

import android.content.Context
import com.revbackup.core.model.TelegramProxyConfig
import java.io.File
import java.io.OutputStream
import java.util.Locale

/**
 * Zero-TDLib stub compiled exclusively into the Local-only (`REVBACKUP_CHANNEL=stable`) build
 * so no TDLib classes or native `.so` binaries are packaged in Local APKs.
 */
internal class TelegramMtprotoClient(@Suppress("UNUSED_PARAMETER") private val context: Context) {

    companion object {
        private val HEX_REGEX = Regex("^[0-9a-fA-F]+$")
        private val BASE64_REGEX = Regex("^[A-Za-z0-9+/_-]+=*$")
        private const val LOCAL_DISABLED_MSG =
            "Telegram Cloud / MTProto is not included in the Local-only build. Install the Cloud release to use Telegram MTProto."

        fun isValidMtprotoSecret(raw: String): Boolean {
            val s = raw.trim()
            if (s.length < 22) return false
            if (HEX_REGEX.matches(s) && s.length % 2 == 0) {
                val lower = s.lowercase(Locale.US)
                return s.length == 32 ||
                    (s.length == 34 && lower.startsWith("dd")) ||
                    (s.length >= 36 && lower.startsWith("ee"))
            }
            return BASE64_REGEX.matches(s) && s.length >= 22
        }

        fun tdToBotApiMessageId(tdMsgId: Long): Long = tdMsgId ushr 20

        fun botApiToTdMessageId(botApiMsgId: Long): Long = botApiMsgId shl 20
    }

    suspend fun pingMtprotoProxy(config: TelegramProxyConfig): Long {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun closeSession() {
        // No-op in Local-only build.
    }

    suspend fun detectRecentChat(botToken: String, config: TelegramProxyConfig): Pair<String, String> {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun connectAndVerify(
        botToken: String,
        chatIdInput: String,
        config: TelegramProxyConfig
    ): Triple<String, String, String> {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun testConnection(
        botToken: String,
        chatId: String,
        config: TelegramProxyConfig
    ): String {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun uploadDocument(
        botToken: String,
        chatId: String,
        file: File,
        caption: String,
        config: TelegramProxyConfig
    ): Pair<String, String> {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun pinMessage(
        botToken: String,
        chatId: String,
        botApiMessageId: String,
        config: TelegramProxyConfig
    ) {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun deleteMessages(
        botToken: String,
        chatId: String,
        botApiMessageIds: List<String>,
        config: TelegramProxyConfig
    ) {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun downloadPinnedIndexJson(
        botToken: String,
        chatId: String,
        indexDocName: String,
        config: TelegramProxyConfig
    ): String? {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }

    suspend fun downloadPartToStream(
        botToken: String,
        chatId: String,
        botApiMessageId: String?,
        remoteFileId: String,
        out: OutputStream,
        config: TelegramProxyConfig
    ) {
        throw IllegalStateException(LOCAL_DISABLED_MSG)
    }
}
