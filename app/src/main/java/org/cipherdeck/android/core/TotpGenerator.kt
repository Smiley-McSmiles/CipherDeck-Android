package org.cipherdeck.android.core

import java.nio.ByteBuffer
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object TotpGenerator {
    data class TotpCode(
        val code: String,
        val remainingSeconds: Int,
        val period: Int,
    )

    fun decodeBase32(input: String): ByteArray {
        val out = ArrayList<Byte>()
        var buffer = 0
        var bitsLeft = 0
        for (ch in input) {
            if (ch.isWhitespace() || ch == '-' || ch == '=') continue
            val upper = ch.uppercaseChar()
            val value = when (upper) {
                in 'A'..'Z' -> upper.code - 'A'.code
                in '2'..'7' -> upper.code - '2'.code + 26
                else -> throw IllegalArgumentException("Invalid Base32 character '$ch' in TOTP secret")
            }
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out.add(((buffer ushr bitsLeft) and 0xFF).toByte())
            }
        }
        require(out.isNotEmpty()) { "TOTP secret cannot be empty" }
        return out.toByteArray()
    }

    fun parseOtpauthUri(uri: String): TotpConfig {
        val trimmed = uri.trim()
        require(trimmed.startsWith("otpauth://totp/")) { "Expected otpauth://totp/ URI" }
        val rest = trimmed.removePrefix("otpauth://totp/")
        val qIdx = rest.indexOf('?')
        require(qIdx >= 0) { "Missing query parameters in otpauth URI" }
        val rawLabel = percentDecode(rest.substring(0, qIdx))
        val query = rest.substring(qIdx + 1)

        var issuer = ""
        val account: String
        val colon = rawLabel.indexOf(':')
        if (colon >= 0) {
            issuer = rawLabel.substring(0, colon).trim()
            account = rawLabel.substring(colon + 1).trim()
        } else {
            account = rawLabel.trim()
        }

        var secret = ""
        var algorithm = TotpAlgorithm.Sha1
        var digits = 6
        var period = 30

        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq).lowercase(Locale.ROOT)
            val v = percentDecode(pair.substring(eq + 1))
            when (k) {
                "secret" -> secret = v.trim().uppercase(Locale.ROOT)
                "issuer" -> if (v.isNotBlank()) issuer = v.trim()
                "algorithm" -> algorithm = when (v.trim().uppercase(Locale.ROOT)) {
                    "SHA1" -> TotpAlgorithm.Sha1
                    "SHA256" -> TotpAlgorithm.Sha256
                    "SHA512" -> TotpAlgorithm.Sha512
                    else -> throw IllegalArgumentException("Unsupported TOTP algorithm: $v")
                }
                "digits" -> {
                    digits = v.trim().toInt()
                    require(digits == 6 || digits == 8) { "TOTP digits must be 6 or 8" }
                }
                "period" -> {
                    period = v.trim().toInt()
                    require(period in 1..300) { "TOTP period out of range" }
                }
            }
        }
        decodeBase32(secret)
        return TotpConfig(secret, issuer, account, algorithm, digits, period)
    }

    fun parseInput(raw: String): TotpConfig? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("otpauth://")) {
            runCatching { parseOtpauthUri(trimmed) }.getOrNull()
        } else {
            runCatching {
                decodeBase32(trimmed)
                TotpConfig(secret = trimmed.uppercase(Locale.ROOT))
            }.getOrNull()
        }
    }

    fun generate(cfg: TotpConfig, unixSeconds: Long = System.currentTimeMillis() / 1000L): TotpCode {
        val period = if (cfg.period <= 0) 30 else cfg.period
        val digits = if (cfg.digits == 8) 8 else 6
        val key = decodeBase32(cfg.secret)
        val counter = ByteBuffer.allocate(8).putLong(unixSeconds / period.toLong()).array()
        val macAlg = when (cfg.algorithm) {
            TotpAlgorithm.Sha1 -> "HmacSHA1"
            TotpAlgorithm.Sha256 -> "HmacSHA256"
            TotpAlgorithm.Sha512 -> "HmacSHA512"
        }
        val mac = Mac.getInstance(macAlg)
        mac.init(SecretKeySpec(key, macAlg))
        val digest = mac.doFinal(counter)
        val offset = digest[digest.size - 1].toInt() and 0x0F
        val binCode = ((digest[offset].toInt() and 0x7F) shl 24) or
            ((digest[offset + 1].toInt() and 0xFF) shl 16) or
            ((digest[offset + 2].toInt() and 0xFF) shl 8) or
            (digest[offset + 3].toInt() and 0xFF)
        var mod = 1
        repeat(digits) { mod *= 10 }
        val otp = binCode % mod
        val code = otp.toString().padStart(digits, '0')
        val rem = period - (unixSeconds % period.toLong()).toInt()
        return TotpCode(code, rem, period)
    }

    private fun percentDecode(s: String): String {
        val bytes = s.toByteArray(Charsets.UTF_8)
        val out = java.io.ByteArrayOutputStream(bytes.size)
        var i = 0
        while (i < bytes.size) {
            if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) {
                val hi = Character.digit(bytes[i + 1].toInt(), 16)
                val lo = Character.digit(bytes[i + 2].toInt(), 16)
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            } else if (bytes[i] == '+'.code.toByte()) {
                out.write(' '.code)
                i++
                continue
            }
            out.write(bytes[i].toInt())
            i++
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }
}
