package com.qrstream.hybrid.pairing

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64

private const val PROTOCOL_VERSION = 3
private const val MAX_QR_CHARS = 1024
private val SESSION_ID_FORMAT = Regex("[A-Za-z0-9_-]{16}")
private val TOKEN_FORMAT = Regex("[A-Za-z0-9_-]{32}")

data class PairingPayload(
    val sessionId: String,
    val token: String,
    val senderName: String,
    val fileCount: Int,
    val totalBytes: Long?,
) {
    fun encode(): String = JSONObject()
        .put("app", "qrstream")
        .put("v", PROTOCOL_VERSION)
        .put("sid", sessionId)
        .put("tok", token)
        .put("name", senderName)
        .put("files", fileCount)
        .put("bytes", totalBytes ?: -1L)
        .toString()

    companion object {
        fun create(senderName: String, fileCount: Int, totalBytes: Long?) = PairingPayload(
            sessionId = randomText(12),
            token = randomText(24),
            senderName = senderName.take(40),
            fileCount = fileCount,
            totalBytes = totalBytes,
        )

        fun parse(text: String): PairingPayload? {
            if (text.length > MAX_QR_CHARS) return null
            return runCatching {
                val json = JSONObject(text)
                require(json.getString("app") == "qrstream")
                require(json.getInt("v") == PROTOCOL_VERSION)
                val sessionId = json.getString("sid")
                val token = json.getString("tok")
                val name = json.getString("name")
                val files = json.getInt("files")
                val bytes = json.getLong("bytes")
                require(SESSION_ID_FORMAT.matches(sessionId))
                require(TOKEN_FORMAT.matches(token))
                require(name.length <= 40 && name.none { it.isISOControl() })
                require(files in 1..10_000)
                require(bytes >= -1L)
                PairingPayload(sessionId, token, name, files, bytes.takeIf { it >= 0L })
            }.getOrNull()
        }

        private fun randomText(byteCount: Int): String {
            val bytes = ByteArray(byteCount)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
