package org.cipherdeck.android

import kotlinx.coroutines.runBlocking
import org.cipherdeck.android.core.Card
import org.cipherdeck.android.core.CardKind
import org.cipherdeck.android.core.EmbeddedSyncConfig
import org.cipherdeck.android.core.Vault
import org.cipherdeck.android.core.VaultCrypto
import org.cipherdeck.android.sync.DownloadOutcome
import org.cipherdeck.android.sync.LocalVaultSnapshot
import org.cipherdeck.android.sync.LockedSyncOutcome
import org.cipherdeck.android.sync.SyncClient
import org.cipherdeck.android.sync.SyncEngine
import org.cipherdeck.android.sync.SyncException
import org.cipherdeck.android.sync.UnlockedSyncOutcome
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class SyncClientTest {
    data class HttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    data class HttpResponse(
        val status: Int,
        val reason: String = "OK",
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private lateinit var serverSocket: ServerSocket
    private lateinit var baseUrl: String
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile
    private var handler: (HttpRequest) -> HttpResponse = { HttpResponse(404, "Not Found") }

    @Before
    fun setUp() {
        serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        baseUrl = "http://127.0.0.1:${serverSocket.localPort}"
        executor.submit {
            while (!serverSocket.isClosed) {
                try {
                    val sock = serverSocket.accept()
                    handleSocket(sock)
                } catch (_: Exception) {
                    break
                }
            }
        }
    }

    @After
    fun tearDown() {
        serverSocket.close()
        executor.shutdownNow()
    }

    private fun handleSocket(sock: Socket) {
        sock.use { s ->
            val inp = BufferedInputStream(s.getInputStream())
            val reqLine = readLine(inp) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0]
            val path = parts[1]

            val headers = linkedMapOf<String, String>()
            while (true) {
                val line = readLine(inp) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) {
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
            }

            val contentLen = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(contentLen)
            var off = 0
            while (off < contentLen) {
                val n = inp.read(body, off, contentLen - off)
                if (n <= 0) break
                off += n
            }

            val resp = handler(HttpRequest(method, path, headers, body))
            val out = s.getOutputStream()
            val headerBytes = buildString {
                append("HTTP/1.1 ${resp.status} ${resp.reason}\r\n")
                append("Content-Length: ${resp.body.size}\r\n")
                append("Connection: close\r\n")
                for ((k, v) in resp.headers) {
                    append("$k: $v\r\n")
                }
                append("\r\n")
            }.toByteArray(Charsets.ISO_8859_1)
            out.write(headerBytes)
            if (resp.body.isNotEmpty()) {
                out.write(resp.body)
            }
            out.flush()
        }
    }

    private fun readLine(inp: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = inp.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("ISO-8859-1")
            if (b == '\n'.code) break
            if (b != '\r'.code) buf.write(b)
        }
        return buf.toString("ISO-8859-1")
    }

    @Test
    fun sanitizeAndNormalize() {
        assertEquals("personal", SyncClient.sanitizeVaultId("personal.cdeck"))
        assertEquals("my_vault_1", SyncClient.sanitizeVaultId("my vault/1.cdeck"))
        assertEquals("default", SyncClient.sanitizeVaultId("..."))
        assertEquals("https://vault.example.com", SyncClient.normalizeBaseUrl("  https://vault.example.com///  "))
        assertFailsWith<IllegalArgumentException> {
            SyncClient.normalizeBaseUrl("ftp://example.com")
        }
    }

    @Test
    fun healthCheckParsesStatusAndVersion() {
        handler = { req ->
            assertEquals("GET", req.method)
            assertEquals("/health", req.path)
            HttpResponse(200, body = """{"status":"ok","version":"0.1.0"}""".toByteArray())
        }
        val h = SyncClient.healthCheck("$baseUrl/")
        assertEquals("ok", h.status)
        assertEquals("0.1.0", h.version)
    }

    @Test
    fun uploadVaultSendsBearerAndReturnsMeta() {
        val payload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x42 }
        val expectedSha = SyncClient.sha256Hex(payload)
        var seenReq: HttpRequest? = null

        handler = { req ->
            seenReq = req
            val resp = """{"vault_id":"personal","size_bytes":${payload.size},"sha256":"$expectedSha","revision":3,"updated_at":"2026-11-28T09:30:00Z"}""".toByteArray()
            HttpResponse(201, "Created", body = resp)
        }

        val meta = SyncClient.uploadVault(baseUrl, "secret-token", "personal.cdeck", payload, ifMatchSha256 = "abc123")
        val req = seenReq!!
        assertEquals("PUT", req.method)
        assertEquals("/api/v1/vaults/personal", req.path)
        assertEquals("Bearer secret-token", req.headers["authorization"])
        assertEquals("application/octet-stream", req.headers["content-type"])
        assertEquals("\"abc123\"", req.headers["if-match"])
        assertContentEquals(payload, req.body)
        assertEquals("personal", meta.vaultId)
        assertEquals(3L, meta.revision)
        assertEquals(expectedSha, meta.sha256)
    }

    @Test
    fun uploadConflictParsesServerMeta() {
        val payload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x11 }
        handler = {
            val resp = """{"error":"conflict","message":"ETag mismatch","server_meta":{"vault_id":"work","size_bytes":128,"sha256":"deadbeef","revision":7,"updated_at":"2026-11-28T09:31:00Z"}}""".toByteArray()
            HttpResponse(409, "Conflict", body = resp)
        }

        val err = assertFailsWith<SyncException> {
            SyncClient.uploadVault(baseUrl, "tok", "work", payload, ifMatchSha256 = "old")
        }
        assertEquals(409, err.statusCode)
        assertEquals("conflict", err.errorCode)
        assertEquals(7L, err.serverMeta?.revision)
        assertEquals("deadbeef", err.serverMeta?.sha256)
    }

    @Test
    fun downloadVaultHandles200And304() {
        val payload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x55 }
        val sha = SyncClient.sha256Hex(payload)

        handler = { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/vaults/default", req.path)
            assertEquals("Bearer tok", req.headers["authorization"])
            val inm = req.headers["if-none-match"]?.trim('"')
            if (inm == sha) {
                HttpResponse(
                    304,
                    "Not Modified",
                    headers = mapOf("ETag" to "\"$sha\"", "X-Vault-Revision" to "4"),
                )
            } else {
                HttpResponse(
                    200,
                    "OK",
                    headers = mapOf("X-Vault-Sha256" to sha, "X-Vault-Revision" to "4"),
                    body = payload,
                )
            }
        }

        val downloaded = assertIs<DownloadOutcome.Downloaded>(
            SyncClient.downloadVault(baseUrl, "tok", "default"),
        )
        assertContentEquals(payload, downloaded.bytes)
        assertEquals(sha, downloaded.sha256)
        assertEquals(4L, downloaded.revision)

        val notModified = assertIs<DownloadOutcome.NotModified>(
            SyncClient.downloadVault(baseUrl, "tok", "default", ifNoneMatchSha256 = sha),
        )
        assertEquals(4L, notModified.revision)
    }

    @Test
    fun getMetaUnauthorizedThrows401() {
        handler = { req ->
            assertEquals("/api/v1/vaults/default/meta", req.path)
            val resp = """{"error":"unauthorized","message":"Invalid token"}""".toByteArray()
            HttpResponse(401, "Unauthorized", body = resp)
        }
        val err = assertFailsWith<SyncException> {
            SyncClient.getMeta(baseUrl, "bad", "default")
        }
        assertEquals(401, err.statusCode)
        assertEquals("unauthorized", err.errorCode)
    }

    @Test
    fun loginSuccessAndUnauthorized() {
        var seenReq: HttpRequest? = null
        handler = { req ->
            seenReq = req
            val body = String(req.body, Charsets.UTF_8)
            if (body.contains("\"alice\"") && body.contains("\"sync-pass\"")) {
                val resp = """{"token":"cds_tok123","username":"alice","expires_at":"2026-12-28T09:56:00Z"}""".toByteArray()
                HttpResponse(200, "OK", body = resp)
            } else {
                val resp = """{"error":"unauthorized","message":"invalid username or password"}""".toByteArray()
                HttpResponse(401, "Unauthorized", body = resp)
            }
        }

        val login = SyncClient.login(baseUrl, "alice", "sync-pass")
        assertEquals("POST", seenReq?.method)
        assertEquals("/api/v1/login", seenReq?.path)
        assertEquals("application/json", seenReq?.headers?.get("content-type"))
        assertEquals("cds_tok123", login.token)
        assertEquals("alice", login.username)
        assertEquals("2026-12-28T09:56:00Z", login.expiresAt)

        val err = assertFailsWith<SyncException> {
            SyncClient.login(baseUrl, "alice", "wrong")
        }
        assertEquals(401, err.statusCode)
        assertEquals("unauthorized", err.errorCode)
    }

    @Test
    fun listVaultsParsesArray() {
        handler = { req ->
            assertEquals("GET", req.method)
            assertEquals("/api/v1/vaults", req.path)
            assertEquals("Bearer cds_tok123", req.headers["authorization"])
            val resp = """{"vaults":[{"vault_id":"personal","size_bytes":4096,"sha256":"aaaa","revision":2,"updated_at":"2026-11-28T09:30:00Z"},{"vault_id":"work","size_bytes":8192,"sha256":"bbbb","revision":5,"updated_at":"2026-11-28T09:40:00Z"}]}""".toByteArray()
            HttpResponse(200, "OK", body = resp)
        }

        val list = SyncClient.listVaults(baseUrl, "cds_tok123")
        assertEquals(2, list.size)
        assertEquals("personal", list[0].vaultId)
        assertEquals(2L, list[0].revision)
        assertEquals("work", list[1].vaultId)
        assertEquals(5L, list[1].revision)
    }

    @Test
    fun embeddedSyncConfigRoundtripsInEncryptedCdeck() {
        val vault = Vault.create("Synced Vault", "Pixel")
        vault.syncConfig = EmbeddedSyncConfig(
            serverUrl = "https://vault.example.com",
            vaultId = "personal",
            username = "alice",
            authToken = "cds_tok123",
        )
        val creds = VaultCrypto.Credentials("master-pw")
        val kdf = VaultCrypto.KdfParams.testFast()
        val encrypted = VaultCrypto.encryptVault(vault, creds, kdf)

        val decrypted = VaultCrypto.decryptVault(encrypted, creds)
        assertEquals(VaultCrypto.SignatureVerification.VerifiedTrusted, decrypted.signature)
        assertEquals(vault.syncConfig, decrypted.vault.syncConfig)
    }

    @Test
    fun legacyVaultWithoutSyncConfigLoadsAndUpgradesCleanly() {
        val legacy = Vault.create("Legacy Vault", "Linux")
        val card = Card.new(CardKind.Login, legacy.deviceId, legacy.deviceName, "GitHub")
        card.username.set("alice", legacy.deviceId, legacy.deviceName)
        card.password.set("s3cr3t", legacy.deviceId, legacy.deviceName)
        card.notesMarkdown.set("Recovery codes", legacy.deviceId, legacy.deviceName)
        legacy.addCard(card)
        val blobHex = legacy.storeBlob("attachment-bytes".toByteArray())
        legacy.syncConfig = null

        val creds = VaultCrypto.Credentials("legacy-master-pw")
        val kdf = VaultCrypto.KdfParams.testFast()
        val legacyBytes = VaultCrypto.encryptVault(legacy, creds, kdf)

        // 1. Legacy .cdeck without sync_config decodes cleanly and preserves all data + signature
        val loaded = VaultCrypto.decryptVault(legacyBytes, creds)
        assertEquals(VaultCrypto.SignatureVerification.VerifiedTrusted, loaded.signature)
        assertEquals(null, loaded.vault.syncConfig)
        assertEquals(1, loaded.vault.activeCards().size)
        val loadedCard = loaded.vault.cards[card.id]!!
        assertEquals("GitHub", loadedCard.title.value)
        assertEquals("alice", loadedCard.username.value)
        assertEquals("s3cr3t", loadedCard.password.value)
        assertEquals("Recovery codes", loadedCard.notesMarkdown.value)
        assertContentEquals("attachment-bytes".toByteArray(), loaded.vault.blobs[blobHex])

        // 2. Clean upgrade: attach sync_config and re-encrypt without losing entries or invalidating signature
        loaded.vault.syncConfig = EmbeddedSyncConfig(
            serverUrl = "https://sync.example.com",
            vaultId = "legacy",
            username = "alice",
            authToken = "cds_upgraded",
        )
        val upgradedBytes = VaultCrypto.encryptVault(loaded.vault, creds, kdf)
        val reloaded = VaultCrypto.decryptVault(upgradedBytes, creds)
        assertEquals(VaultCrypto.SignatureVerification.VerifiedTrusted, reloaded.signature)
        assertEquals(loaded.vault.syncConfig, reloaded.vault.syncConfig)
        assertEquals("GitHub", reloaded.vault.cards[card.id]?.title?.value)
        assertEquals("s3cr3t", reloaded.vault.cards[card.id]?.password?.value)
        assertContentEquals("attachment-bytes".toByteArray(), reloaded.vault.blobs[blobHex])
    }

    @Test
    fun uploadVaultIfNoneMatchStarSetsHeader() {
        val payload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x33 }
        val expectedSha = SyncClient.sha256Hex(payload)
        var seenReq: HttpRequest? = null

        handler = { req ->
            seenReq = req
            val resp = """{"vault_id":"personal","size_bytes":${payload.size},"sha256":"$expectedSha","revision":1,"updated_at":"2026-11-28T10:00:00Z"}""".toByteArray()
            HttpResponse(201, "Created", body = resp)
        }

        val meta = SyncClient.uploadVault(
            rawBaseUrl = baseUrl,
            token = "tok",
            vaultId = "personal",
            bytes = payload,
            ifNoneMatchStar = true,
        )
        assertEquals("*", seenReq?.headers?.get("if-none-match"))
        assertEquals(null, seenReq?.headers?.get("if-match"))
        assertEquals(1L, meta.revision)
    }

    @Test
    fun syncUnlockedMergesRemoteAndLocalEditsWithIfMatch() = runBlocking {
        val creds = VaultCrypto.Credentials("master-pw")
        val kdf = VaultCrypto.KdfParams.testFast()
        val syncCfg = EmbeddedSyncConfig(
            serverUrl = baseUrl,
            vaultId = "personal",
            username = "alice",
            authToken = "tok",
        )

        // Base vault with one shared card and one card that remote will tombstone
        val base = Vault.create("Personal", "Desktop")
        base.syncConfig = syncCfg
        val sharedCard = Card.new(CardKind.Login, base.deviceId, base.deviceName, "Shared")
        val toDeleteCard = Card.new(CardKind.Login, base.deviceId, base.deviceName, "OldEntry")
        base.addCard(sharedCard)
        base.addCard(toDeleteCard)
        val baseBytes = VaultCrypto.encryptVault(base, creds, kdf)
        val lastSyncedSha = SyncClient.sha256Hex(baseBytes)

        // Remote edit: adds RemoteCard and tombstones OldEntry
        val remoteVault = base.deepCopy()
        val remoteCard = Card.new(CardKind.Login, remoteVault.deviceId, "Laptop", "RemoteCard")
        remoteVault.addCard(remoteCard)
        remoteVault.cards[toDeleteCard.id]!!.markDeleted(remoteVault.deviceId)
        var serverBytes = VaultCrypto.encryptVault(remoteVault, creds, kdf)
        var serverSha = SyncClient.sha256Hex(serverBytes)
        var serverRev = 2L

        // Local edit: adds LocalCard + blob
        var localVault = base.deepCopy()
        val localCard = Card.new(CardKind.Login, localVault.deviceId, "Pixel", "LocalCard")
        val blobHex = localVault.storeBlob("local-blob".toByteArray())
        localCard.attachments["secret.txt"] = org.cipherdeck.android.core.LwwField(
            value = org.cipherdeck.android.core.AttachmentRef(
                blake3Hex = blobHex,
                filename = "secret.txt",
                size = 10L,
            ),
            hlc = org.cipherdeck.android.core.Hlc(System.currentTimeMillis(), 0, localVault.deviceId),
            authorDevice = "Pixel",
        )
        localVault.addCard(localCard)
        var localBytes = VaultCrypto.encryptVault(localVault, creds, kdf)

        var seenPutIfMatch: String? = null
        handler = { req ->
            when {
                req.method == "GET" && req.path == "/api/v1/vaults/personal/meta" -> {
                    val body = """{"vault_id":"personal","size_bytes":${serverBytes.size},"sha256":"$serverSha","revision":$serverRev,"updated_at":"2026-11-28T10:05:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                req.method == "GET" && req.path == "/api/v1/vaults/personal" -> {
                    HttpResponse(
                        200,
                        "OK",
                        headers = mapOf("X-Vault-Sha256" to serverSha, "X-Vault-Revision" to serverRev.toString()),
                        body = serverBytes,
                    )
                }
                req.method == "PUT" && req.path == "/api/v1/vaults/personal" -> {
                    seenPutIfMatch = req.headers["if-match"]
                    assertEquals("\"$serverSha\"", seenPutIfMatch)
                    serverBytes = req.body
                    serverSha = SyncClient.sha256Hex(serverBytes)
                    serverRev++
                    val body = """{"vault_id":"personal","size_bytes":${serverBytes.size},"sha256":"$serverSha","revision":$serverRev,"updated_at":"2026-11-28T10:06:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                else -> HttpResponse(404, "Not Found")
            }
        }

        val outcome = SyncEngine.syncUnlocked(
            serverUrl = baseUrl,
            token = "tok",
            vaultId = "personal",
            lastSha256 = lastSyncedSha,
            creds = creds,
            kdf = kdf,
            readLocalState = { LocalVaultSnapshot(localVault.deepCopy(), localBytes) },
            saveMergedLocally = { merged, bytes ->
                localVault = merged
                localBytes = bytes
            },
        )

        val mergedOutcome = assertIs<UnlockedSyncOutcome.MergedAndUploaded>(outcome)
        assertEquals(3L, mergedOutcome.meta.revision)
        assertEquals(serverSha, mergedOutcome.meta.sha256)
        assertEquals(syncCfg, mergedOutcome.mergedVault.syncConfig)

        val dec = VaultCrypto.decryptVault(serverBytes, creds)
        assertEquals(syncCfg, dec.vault.syncConfig)
        assertEquals("Shared", dec.vault.cards[sharedCard.id]?.title?.value)
        assertEquals("RemoteCard", dec.vault.cards[remoteCard.id]?.title?.value)
        assertEquals("LocalCard", dec.vault.cards[localCard.id]?.title?.value)
        assertEquals(true, dec.vault.cards[toDeleteCard.id]?.isDeleted())
        assertContentEquals("local-blob".toByteArray(), dec.vault.blobs[blobHex])
    }

    @Test
    fun syncUnlockedRetriesOn409ConflictAndMerges() = runBlocking {
        val creds = VaultCrypto.Credentials("master-pw")
        val kdf = VaultCrypto.KdfParams.testFast()

        val base = Vault.create("Work", "Pixel")
        val baseBytes = VaultCrypto.encryptVault(base, creds, kdf)
        val sha1 = SyncClient.sha256Hex(baseBytes)

        // Remote advances to sha2 right as our first PUT arrives
        val remoteV2 = base.deepCopy()
        val remoteCard = Card.new(CardKind.Login, remoteV2.deviceId, "Laptop", "FromLaptop")
        remoteV2.addCard(remoteCard)
        var serverBytes = VaultCrypto.encryptVault(remoteV2, creds, kdf)
        var serverSha = SyncClient.sha256Hex(serverBytes)
        var serverRev = 2L

        var localVault = base.deepCopy()
        val localCard = Card.new(CardKind.Login, localVault.deviceId, "Pixel", "FromPixel")
        localVault.addCard(localCard)
        var localBytes = VaultCrypto.encryptVault(localVault, creds, kdf)

        var metaCalls = 0
        var putCalls = 0
        handler = { req ->
            when {
                req.method == "GET" && req.path == "/api/v1/vaults/work/meta" -> {
                    metaCalls++
                    val reportedSha = if (metaCalls == 1) sha1 else serverSha
                    val reportedRev = if (metaCalls == 1) 1L else serverRev
                    val body = """{"vault_id":"work","size_bytes":${serverBytes.size},"sha256":"$reportedSha","revision":$reportedRev,"updated_at":"2026-11-28T10:05:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                req.method == "GET" && req.path == "/api/v1/vaults/work" -> {
                    HttpResponse(200, "OK", headers = mapOf("X-Vault-Sha256" to serverSha), body = serverBytes)
                }
                req.method == "PUT" && req.path == "/api/v1/vaults/work" -> {
                    putCalls++
                    if (req.headers["if-match"] == "\"$sha1\"") {
                        val err = """{"error":"conflict","message":"ETag mismatch"}""".toByteArray()
                        HttpResponse(409, "Conflict", body = err)
                    } else {
                        assertEquals("\"$serverSha\"", req.headers["if-match"])
                        serverBytes = req.body
                        serverSha = SyncClient.sha256Hex(serverBytes)
                        serverRev++
                        val body = """{"vault_id":"work","size_bytes":${serverBytes.size},"sha256":"$serverSha","revision":$serverRev,"updated_at":"2026-11-28T10:06:00Z"}""".toByteArray()
                        HttpResponse(200, "OK", body = body)
                    }
                }
                else -> HttpResponse(404, "Not Found")
            }
        }

        val outcome = SyncEngine.syncUnlocked(
            serverUrl = baseUrl,
            token = "tok",
            vaultId = "work",
            lastSha256 = sha1,
            creds = creds,
            kdf = kdf,
            readLocalState = { LocalVaultSnapshot(localVault.deepCopy(), localBytes) },
            saveMergedLocally = { merged, bytes ->
                localVault = merged
                localBytes = bytes
            },
        )

        val merged = assertIs<UnlockedSyncOutcome.MergedAndUploaded>(outcome)
        assertEquals(2, putCalls)
        assertEquals(3L, merged.meta.revision)
        val dec = VaultCrypto.decryptVault(serverBytes, creds)
        assertEquals("FromLaptop", dec.vault.cards[remoteCard.id]?.title?.value)
        assertEquals("FromPixel", dec.vault.cards[localCard.id]?.title?.value)
    }

    @Test
    fun syncUnlockedDecryptionFailureAbortsWithoutOverwriting() = runBlocking {
        val localCreds = VaultCrypto.Credentials("local-pw")
        val remoteCreds = VaultCrypto.Credentials("different-remote-pw")
        val kdf = VaultCrypto.KdfParams.testFast()

        val localVault = Vault.create("Local", "Pixel")
        val localBytes = VaultCrypto.encryptVault(localVault, localCreds, kdf)
        val remoteVault = Vault.create("Remote", "Desktop")
        val remoteBytes = VaultCrypto.encryptVault(remoteVault, remoteCreds, kdf)
        val remoteSha = SyncClient.sha256Hex(remoteBytes)

        var savedCalled = false
        var putCalled = false
        handler = { req ->
            when {
                req.method == "GET" && req.path == "/api/v1/vaults/personal/meta" -> {
                    val body = """{"vault_id":"personal","size_bytes":${remoteBytes.size},"sha256":"$remoteSha","revision":2,"updated_at":"2026-11-28T10:05:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                req.method == "GET" && req.path == "/api/v1/vaults/personal" -> {
                    HttpResponse(200, "OK", headers = mapOf("X-Vault-Sha256" to remoteSha), body = remoteBytes)
                }
                req.method == "PUT" -> {
                    putCalled = true
                    HttpResponse(200, "OK")
                }
                else -> HttpResponse(404, "Not Found")
            }
        }

        val err = assertFailsWith<SyncException> {
            SyncEngine.syncUnlocked(
                serverUrl = baseUrl,
                token = "tok",
                vaultId = "personal",
                lastSha256 = "old-sha",
                creds = localCreds,
                kdf = kdf,
                readLocalState = { LocalVaultSnapshot(localVault.deepCopy(), localBytes) },
                saveMergedLocally = { _, _ -> savedCalled = true },
            )
        }
        assertEquals("decrypt_failed", err.errorCode)
        assertEquals(false, savedCalled)
        assertEquals(false, putCalled)
    }

    @Test
    fun syncLockedBackground409DoesNotOverwrite() {
        val localPayload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x11 }
        val remotePayload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x22 }
        val remoteSha = SyncClient.sha256Hex(remotePayload)
        val lastSha = "previous-synced-sha"

        var putCalled = false
        handler = { req ->
            when {
                req.method == "GET" && req.path == "/api/v1/vaults/personal/meta" -> {
                    val body = """{"vault_id":"personal","size_bytes":${remotePayload.size},"sha256":"$remoteSha","revision":5,"updated_at":"2026-11-28T10:05:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                req.method == "PUT" -> {
                    putCalled = true
                    HttpResponse(409, "Conflict", body = """{"error":"conflict","message":"ETag mismatch"}""".toByteArray())
                }
                else -> HttpResponse(404, "Not Found")
            }
        }

        // Case 1: remote sha256 != lastSha256 -> never even attempts PUT
        val outcome1 = SyncEngine.syncLockedBackground(
            serverUrl = baseUrl,
            token = "tok",
            vaultId = "personal",
            lastSha256 = lastSha,
            localBytes = localPayload,
        )
        val needsUnlock1 = assertIs<LockedSyncOutcome.RemoteChangedNeedsUnlock>(outcome1)
        assertEquals("Remote vault updated — open & unlock app to merge", needsUnlock1.message)
        assertEquals(false, putCalled)

        // Case 2: remote sha256 == lastSha256 during meta check, but PUT races and returns 409 -> never overwrites
        val outcome2 = SyncEngine.syncLockedBackground(
            serverUrl = baseUrl,
            token = "tok",
            vaultId = "personal",
            lastSha256 = remoteSha,
            localBytes = localPayload,
        )
        val needsUnlock2 = assertIs<LockedSyncOutcome.RemoteChangedNeedsUnlock>(outcome2)
        assertEquals("Remote vault updated — open & unlock app to merge", needsUnlock2.message)
        assertEquals(true, putCalled)
    }

    @Test
    fun syncLockedBackgroundUploadsWithIfMatchWhenRemoteUnchanged() {
        val localPayload = VaultCrypto.FILE_MAGIC + ByteArray(96) { 0x44 }
        val localSha = SyncClient.sha256Hex(localPayload)
        val lastSha = "prior-sha-123"
        var seenIfMatch: String? = null

        handler = { req ->
            when {
                req.method == "GET" && req.path == "/api/v1/vaults/personal/meta" -> {
                    val body = """{"vault_id":"personal","size_bytes":128,"sha256":"$lastSha","revision":3,"updated_at":"2026-11-28T10:05:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                req.method == "PUT" && req.path == "/api/v1/vaults/personal" -> {
                    seenIfMatch = req.headers["if-match"]
                    val body = """{"vault_id":"personal","size_bytes":${localPayload.size},"sha256":"$localSha","revision":4,"updated_at":"2026-11-28T10:06:00Z"}""".toByteArray()
                    HttpResponse(200, "OK", body = body)
                }
                else -> HttpResponse(404, "Not Found")
            }
        }

        val outcome = SyncEngine.syncLockedBackground(
            serverUrl = baseUrl,
            token = "tok",
            vaultId = "personal",
            lastSha256 = lastSha,
            localBytes = localPayload,
        )
        val uploaded = assertIs<LockedSyncOutcome.Uploaded>(outcome)
        assertEquals("\"$lastSha\"", seenIfMatch)
        assertEquals(false, uploaded.created)
        assertEquals(4L, uploaded.meta.revision)
        assertEquals(localSha, uploaded.meta.sha256)
    }
}
