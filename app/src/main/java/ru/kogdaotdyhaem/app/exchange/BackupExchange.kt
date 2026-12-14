package ru.kogdaotdyhaem.app.exchange

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Transport envelope only. The caller must validate the application's typed schema and display a
 * preview before applying the restore, then perform merge or replacement in one DB transaction.
 */
object BackupExchange {
    const val FILE_EXTENSION = "kogdabackup"
    const val MIME_TYPE = "application/octet-stream"
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024
    const val MAX_FILE_BYTES = MAX_PAYLOAD_BYTES + 64
    private const val MAGIC = 0x4b4f4742 // KOGB
    private const val VERSION = 1
    private const val FLAG_PLAINTEXT = 0
    private const val FLAG_ENCRYPTED = 1
    private const val FIXED_HEADER = 10
    private const val SHA256_BYTES = 32
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val FULL_ENCRYPTED_HEADER = FIXED_HEADER + SALT_BYTES + IV_BYTES
    private const val PBKDF2_ROUNDS = 600_000
    private const val MAX_JSON_DEPTH = 64
    private const val MAX_JSON_STRUCTURAL_CHARS = 250_000
    private val random by lazy { SecureRandom() }
    private val numberPattern = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    /** Password is never written to the file, and remains owned by the caller. */
    fun encode(payloadJson: String, password: CharArray? = null): ByteArray {
        requireExchange(payloadJson.length <= MAX_PAYLOAD_BYTES, ExchangeProblem.TOO_LARGE)
        val payload = utf8(payloadJson, ExchangeProblem.INVALID_DATA)
        try {
            requireExchange(payload.size <= MAX_PAYLOAD_BYTES, ExchangeProblem.TOO_LARGE)
            validateJson(payloadJson, ExchangeProblem.INVALID_DATA)
            if (password == null) {
                val result = ByteArray(FIXED_HEADER + payload.size + SHA256_BYTES)
                writeHeader(result, FLAG_PLAINTEXT, payload.size)
                payload.copyInto(result, FIXED_HEADER)
                sha256(result, FIXED_HEADER + payload.size).copyInto(result, FIXED_HEADER + payload.size)
                return result
            }
            validatePassword(password, ExchangeProblem.INVALID_DATA)
            val result = ByteArray(FULL_ENCRYPTED_HEADER + payload.size + TAG_BYTES)
            writeHeader(result, FLAG_ENCRYPTED, payload.size)
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
            val iv = ByteArray(IV_BYTES).also(random::nextBytes)
            salt.copyInto(result, FIXED_HEADER)
            iv.copyInto(result, FIXED_HEADER + SALT_BYTES)
            try {
                val cipher = newCipher(Cipher.ENCRYPT_MODE, password, salt, iv)
                cipher.updateAAD(result, 0, FULL_ENCRYPTED_HEADER)
                val written = cipher.doFinal(payload, 0, payload.size, result, FULL_ENCRYPTED_HEADER)
                requireExchange(written == payload.size + TAG_BYTES, ExchangeProblem.CRYPTO_UNAVAILABLE)
                return result
            } catch (_: GeneralSecurityException) {
                exchangeFailure(ExchangeProblem.CRYPTO_UNAVAILABLE)
            }
        } finally {
            payload.fill(0)
        }
    }

    /** Reads up to the format limit and leaves ownership of the stream with the caller. */
    fun readBytes(input: InputStream): ByteArray = readLimited(input, MAX_FILE_BYTES)

    fun read(input: InputStream, password: CharArray? = null): String = decode(readBytes(input), password)

    /** Structural check only; a matching password still has to authenticate the contents. */
    fun requiresPassword(bytes: ByteArray): Boolean = parseHeader(bytes).encrypted

    fun decode(bytes: ByteArray, password: CharArray? = null): String {
        val header = parseHeader(bytes)
        val payload = if (header.encrypted) {
            val actualPassword = password ?: exchangeFailure(ExchangeProblem.PASSWORD_REQUIRED)
            validatePassword(actualPassword, ExchangeProblem.PASSWORD_OR_DAMAGE)
            try {
                val salt = bytes.copyOfRange(FIXED_HEADER, FIXED_HEADER + SALT_BYTES)
                val iv = bytes.copyOfRange(FIXED_HEADER + SALT_BYTES, FULL_ENCRYPTED_HEADER)
                val cipher = newCipher(Cipher.DECRYPT_MODE, actualPassword, salt, iv)
                cipher.updateAAD(bytes, 0, FULL_ENCRYPTED_HEADER)
                cipher.doFinal(bytes, FULL_ENCRYPTED_HEADER, header.length + TAG_BYTES)
            } catch (_: BadPaddingException) {
                exchangeFailure(ExchangeProblem.PASSWORD_OR_DAMAGE)
            } catch (_: GeneralSecurityException) {
                exchangeFailure(ExchangeProblem.CRYPTO_UNAVAILABLE)
            }
        } else {
            val payloadEnd = FIXED_HEADER + header.length
            requireExchange(MessageDigest.isEqual(bytes.copyOfRange(payloadEnd, bytes.size), sha256(bytes, payloadEnd)), ExchangeProblem.CORRUPT)
            bytes.copyOfRange(FIXED_HEADER, payloadEnd)
        }
        try {
            requireExchange(payload.size == header.length, ExchangeProblem.CORRUPT)
            return utf8(payload, ExchangeProblem.CORRUPT).also { validateJson(it, ExchangeProblem.CORRUPT) }
        } finally {
            payload.fill(0)
        }
    }

    private fun validatePassword(password: CharArray, problem: ExchangeProblem) {
        requireExchange(password.size in 1..256, problem)
    }

    private fun newCipher(mode: Int, password: CharArray, salt: ByteArray, iv: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, PBKDF2_ROUNDS, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BYTES * 8, iv))
            }
        } finally {
            key.fill(0)
        }
    }

    private fun writeHeader(bytes: ByteArray, mode: Int, length: Int) {
        ByteBuffer.wrap(bytes).putInt(MAGIC).put(VERSION.toByte()).put(mode.toByte()).putInt(length)
    }

    private data class Header(val encrypted: Boolean, val length: Int)

    private fun parseHeader(bytes: ByteArray): Header {
        requireExchange(bytes.size <= MAX_FILE_BYTES, ExchangeProblem.TOO_LARGE)
        requireExchange(bytes.size >= FIXED_HEADER, ExchangeProblem.WRONG_FORMAT)
        val header = ByteBuffer.wrap(bytes)
        requireExchange(header.int == MAGIC, ExchangeProblem.WRONG_FORMAT)
        requireExchange(header.get().toInt() == VERSION, ExchangeProblem.UNSUPPORTED_VERSION)
        val encrypted = when (header.get().toInt()) {
            FLAG_PLAINTEXT -> false
            FLAG_ENCRYPTED -> true
            else -> exchangeFailure(ExchangeProblem.UNSUPPORTED_VERSION)
        }
        val length = header.int
        requireExchange(length in 2..MAX_PAYLOAD_BYTES, ExchangeProblem.CORRUPT)
        val extra = if (encrypted) FULL_ENCRYPTED_HEADER + TAG_BYTES else FIXED_HEADER + SHA256_BYTES
        requireExchange(bytes.size == length + extra, ExchangeProblem.CORRUPT)
        return Header(encrypted, length)
    }

    private fun sha256(bytes: ByteArray, length: Int): ByteArray =
        MessageDigest.getInstance("SHA-256").also { it.update(bytes, 0, length) }.digest()

    private fun validateJson(payload: String, problem: ExchangeProblem) {
        var depth = 0
        var structure = 0
        var insideString = false
        var isEscaped = false
        // Bound tree-parser recursion and allocation before parsing a possibly untrusted file.
        for (c in payload) {
            if (insideString) {
                requireExchange(c.code >= 0x20, problem)
                if (isEscaped) isEscaped = false
                else if (c == '\\') isEscaped = true
                else if (c == '"') insideString = false
            } else {
                when (c) {
                    '"' -> insideString = true
                    '{', '[' -> {
                        depth++
                        requireExchange(depth <= MAX_JSON_DEPTH, problem)
                        structure++
                    }
                    '}', ']' -> {
                        depth--
                        requireExchange(depth >= 0, problem)
                    }
                    ',', ':' -> structure++
                }
                requireExchange(structure <= MAX_JSON_STRUCTURAL_CHARS, problem)
            }
        }
        requireExchange(depth == 0 && !insideString && !isEscaped, problem)
        val root = try {
            Json.parseToJsonElement(payload)
        } catch (_: SerializationException) {
            exchangeFailure(problem)
        } catch (_: IllegalArgumentException) {
            exchangeFailure(problem)
        }
        requireExchange(root is JsonObject && hasStrictJsonPrimitives(root), problem)
    }

    private fun hasStrictJsonPrimitives(value: JsonElement): Boolean = when (value) {
        is JsonObject -> value.values.all(::hasStrictJsonPrimitives)
        is JsonArray -> value.all(::hasStrictJsonPrimitives)
        JsonNull -> true
        is JsonPrimitive -> value.isString || value.content == "true" || value.content == "false" ||
            numberPattern.matches(value.content)
    }
}

