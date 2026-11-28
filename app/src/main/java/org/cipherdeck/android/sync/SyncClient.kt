package org.cipherdeck.android.sync

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class VaultMeta(
    val vaultId: String,
    val sizeBytes: Long,
    val sha256: String,
    val revision: Long,
    val updatedAt: String,
)

data class HealthStatus(
    val status: String,
    val version: String,
)

data class LoginResponse(
    val token: String,
    val username: String,
    val expiresAt: String,
)

sealed class DownloadOutcome {
    data class NotModified(
        val sha256: String?,
        val revision: Long?,
    ) : DownloadOutcome()

    data class Downloaded(
        val bytes: ByteArray,
        val sha256: String,
        val revision: Long?,
    ) : DownloadOutcome()
}

class SyncException(
    val statusCode: Int,
    val errorCode: String,
    override val message: String,
    val serverMeta: VaultMeta? = null,
    val retryable: Boolean = statusCode == 429 || statusCode >= 500 || statusCode == 0,
) : Exception(message)

object SyncClient {
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private val VAULT_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")

    fun normalizeBaseUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Server URL must start with http:// or https://"
        }
        return trimmed
    }

    fun sanitizeVaultId(raw: String): String {
        var s = raw.trim()
        if (s.endsWith(".cdeck", ignoreCase = true)) {
            s = s.dropLast(6)
        }
        s = s.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trimStart('.', '_', '-')
            .take(64)
        return if (s.isNotEmpty() && VAULT_ID_REGEX.matches(s) && !s.contains("..")) s else "default"
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun healthCheck(rawBaseUrl: String): HealthStatus {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val conn = openConnection("$baseUrl/health", "GET", token = null)
        return try {
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw parseError(code, body)
            }
            HealthStatus(
                status = extractJsonString(body, "status") ?: "ok",
                version = extractJsonString(body, "version") ?: "unknown",
            )
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    fun login(rawBaseUrl: String, username: String, password: String): LoginResponse {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val user = username.trim()
        require(user.isNotEmpty()) { "Username is required" }
        require(password.isNotEmpty()) { "Sync password is required" }

        val payload = """{"username":"${escapeJson(user)}","password":"${escapeJson(password)}"}"""
            .toByteArray(Charsets.UTF_8)
        val conn = openConnection("$baseUrl/api/v1/login", "POST", token = null)
        return try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(payload) }

            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw parseError(code, body)
            }
            val token = extractJsonString(body, "token")
                ?: throw SyncException(code, "invalid_response", "Missing token in login response")
            LoginResponse(
                token = token,
                username = extractJsonString(body, "username") ?: user,
                expiresAt = extractJsonString(body, "expires_at") ?: "",
            )
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    fun listVaults(rawBaseUrl: String, token: String): List<VaultMeta> {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        require(token.isNotBlank()) { "Auth token is required" }

        val conn = openConnection("$baseUrl/api/v1/vaults", "GET", token)
        return try {
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw parseError(code, body)
            }
            parseVaultMetaList(body)
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    fun getMeta(rawBaseUrl: String, token: String, vaultId: String): VaultMeta {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val id = sanitizeVaultId(vaultId)
        require(token.isNotBlank()) { "Auth token is required" }

        val conn = openConnection("$baseUrl/api/v1/vaults/$id/meta", "GET", token)
        return try {
            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw parseError(code, body)
            }
            parseVaultMeta(body) ?: throw SyncException(code, "invalid_response", "Invalid server metadata")
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    fun uploadVault(
        rawBaseUrl: String,
        token: String,
        vaultId: String,
        bytes: ByteArray,
        ifMatchSha256: String? = null,
        ifNoneMatchStar: Boolean = false,
    ): VaultMeta {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val id = sanitizeVaultId(vaultId)
        require(token.isNotBlank()) { "Auth token is required" }
        require(bytes.size >= 96) { "Invalid .cdeck file (too small)" }

        val conn = openConnection("$baseUrl/api/v1/vaults/$id", "PUT", token)
        return try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/octet-stream")
            if (!ifMatchSha256.isNullOrBlank()) {
                conn.setRequestProperty("If-Match", "\"${ifMatchSha256.trim('"')}\"")
            } else if (ifNoneMatchStar) {
                conn.setRequestProperty("If-None-Match", "*")
            }
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }

            val code = conn.responseCode
            val body = readBody(conn, code)
            if (code !in 200..299) {
                throw parseError(code, body)
            }
            parseVaultMeta(body) ?: VaultMeta(
                vaultId = id,
                sizeBytes = bytes.size.toLong(),
                sha256 = conn.getHeaderField("X-Vault-Sha256")
                    ?: stripQuotes(conn.getHeaderField("ETag"))
                    ?: sha256Hex(bytes),
                revision = conn.getHeaderField("X-Vault-Revision")?.toLongOrNull() ?: 0L,
                updatedAt = "",
            )
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    fun downloadVault(
        rawBaseUrl: String,
        token: String,
        vaultId: String,
        ifNoneMatchSha256: String? = null,
    ): DownloadOutcome {
        val baseUrl = normalizeBaseUrl(rawBaseUrl)
        val id = sanitizeVaultId(vaultId)
        require(token.isNotBlank()) { "Auth token is required" }

        val conn = openConnection("$baseUrl/api/v1/vaults/$id", "GET", token)
        return try {
            if (!ifNoneMatchSha256.isNullOrBlank()) {
                conn.setRequestProperty("If-None-Match", "\"${ifNoneMatchSha256.trim('"')}\"")
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                return DownloadOutcome.NotModified(
                    sha256 = conn.getHeaderField("X-Vault-Sha256") ?: stripQuotes(conn.getHeaderField("ETag")),
                    revision = conn.getHeaderField("X-Vault-Revision")?.toLongOrNull(),
                )
            }
            if (code !in 200..299) {
                val errBody = readBody(conn, code)
                throw parseError(code, errBody)
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            val sha = conn.getHeaderField("X-Vault-Sha256")
                ?: stripQuotes(conn.getHeaderField("ETag"))
                ?: sha256Hex(bytes)
            val rev = conn.getHeaderField("X-Vault-Revision")?.toLongOrNull()
            DownloadOutcome.Downloaded(bytes = bytes, sha256 = sha, revision = rev)
        } catch (e: IOException) {
            throw SyncException(0, "network_error", e.message ?: "Network error", retryable = true)
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(urlStr: String, method: String, token: String?): HttpURLConnection {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection)
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.useCaches = false
        if (!token.isNullOrBlank()) {
            conn.setRequestProperty("Authorization", "Bearer ${token.trim()}")
        }
        return conn
    }

    private fun readBody(conn: HttpURLConnection, code: Int): String {
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        return stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
    }

    private fun stripQuotes(etag: String?): String? =
        etag?.trim()?.removePrefix("W/")?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }

    private fun parseError(code: Int, body: String): SyncException {
        val defaultCode = when (code) {
            400 -> "bad_request"
            401 -> "unauthorized"
            404 -> "not_found"
            409 -> "conflict"
            413 -> "payload_too_large"
            429 -> "rate_limited"
            in 500..599 -> "internal_error"
            else -> "http_$code"
        }
        val errCode = extractJsonString(body, "error") ?: defaultCode
        val msg = extractJsonString(body, "message") ?: "HTTP $code"
        val serverMeta = extractNestedObject(body, "server_meta")?.let { parseVaultMeta(it) }
        return SyncException(
            statusCode = code,
            errorCode = errCode,
            message = "$msg ($errCode)",
            serverMeta = serverMeta,
        )
    }

    internal fun parseVaultMeta(json: String): VaultMeta? {
        val vaultId = extractJsonString(json, "vault_id") ?: return null
        val sha256 = extractJsonString(json, "sha256") ?: return null
        val sizeBytes = extractJsonLong(json, "size_bytes") ?: 0L
        val revision = extractJsonLong(json, "revision") ?: 0L
        val updatedAt = extractJsonString(json, "updated_at") ?: ""
        return VaultMeta(
            vaultId = vaultId,
            sizeBytes = sizeBytes,
            sha256 = sha256,
            revision = revision,
            updatedAt = updatedAt,
        )
    }

    internal fun parseVaultMetaList(json: String): List<VaultMeta> {
        val arrMatch = Regex(""""vaults"\s*:\s*\[""").find(json) ?: return emptyList()
        val start = arrMatch.range.last + 1
        val out = mutableListOf<VaultMeta>()
        var i = start
        var inString = false
        var escaped = false
        var objStart = -1
        var depth = 0
        while (i < json.length) {
            val c = json[i]
            if (escaped) {
                escaped = false
            } else if (c == '\\' && inString) {
                escaped = true
            } else if (c == '"') {
                inString = !inString
            } else if (!inString) {
                when (c) {
                    '{' -> {
                        if (depth == 0) objStart = i
                        depth++
                    }
                    '}' -> {
                        depth--
                        if (depth == 0 && objStart >= 0) {
                            parseVaultMeta(json.substring(objStart, i + 1))?.let { out.add(it) }
                            objStart = -1
                        }
                    }
                    ']' -> if (depth == 0) break
                }
            }
            i++
        }
        return out
    }

    private fun escapeJson(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(c)
            }
        }
    }

    private fun extractJsonString(json: String, key: String): String? {
        val regex = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:[^"\\]|\\.)*)"""")
        val match = regex.find(json) ?: return null
        return match.groupValues[1]
            .replace("\\\"", "\"")
            .replace("\\\\", "\\")
            .replace("\\n", "\n")
            .replace("\\r", "\r")
            .replace("\\t", "\t")
    }

    private fun extractJsonLong(json: String, key: String): Long? {
        val regex = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
        return regex.find(json)?.groupValues?.get(1)?.toLongOrNull()
    }

    private fun extractNestedObject(json: String, key: String): String? {
        val keyRegex = Regex(""""${Regex.escape(key)}"\s*:\s*\{""")
        val match = keyRegex.find(json) ?: return null
        val start = match.range.last
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until json.length) {
            val c = json[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) return json.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
