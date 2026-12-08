package com.aus.deutschflow.data.local.backup

import java.io.FilterOutputStream
import java.io.OutputStream
import java.util.Base64
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Portable, passphrase-based encryption for DeutschFlow library backups.
 *
 * Uses standard, widely-supported primitives:
 * - PBKDF2 with HMAC-SHA256 (210,000 iterations, 16-byte random salt, 256-bit key)
 * - AES-256-GCM (12-byte random IV, 128-bit authentication tag)
 *
 * Deliberately does NOT use the device Android Keystore key, so that backups can be
 * safely transferred and restored on other devices or after a full device wipe.
 */
object BackupCrypto {

    const val ENCRYPTED_FORMAT = "deutschflow-library-encrypted"
    const val ENCRYPTED_VERSION = 1
    const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
    const val ITERATIONS = 210_000
    const val KEY_LENGTH_BITS = 256
    const val SALT_LENGTH_BYTES = 16
    const val IV_LENGTH_BYTES = 12
    const val TAG_LENGTH_BITS = 128

    const val MIN_ITERATIONS = 50_000
    const val MAX_ITERATIONS = 1_000_000
    const val MIN_SALT_BYTES = 16
    const val MAX_SALT_BYTES = 64
    const val MAX_CIPHERTEXT_BYTES = com.aus.deutschflow.data.local.backup.MAX_CIPHERTEXT_BYTES

    private val secureRandom = SecureRandom()

    fun isEncryptedBackup(json: JSONObject): Boolean {
        return json.optString("format") == ENCRYPTED_FORMAT
    }

    fun encrypt(plainText: String, passphrase: CharArray): String {
        val (header, ciphertext) = encryptPayload(plainText, passphrase)
        return header.put("ciphertext", Base64.getEncoder().encodeToString(ciphertext)).toString()
    }

    internal fun encryptToStream(plainText: String, passphrase: CharArray, output: OutputStream) {
        val (header, ciphertext) = encryptPayload(plainText, passphrase)
        val prefix = header.toString().dropLast(1) + ",\"ciphertext\":\""
        output.write(prefix.toByteArray(Charsets.UTF_8))
        // Closing the encoder writes its padding. Keep the document open for the JSON suffix.
        val envelope = object : FilterOutputStream(output) {
            override fun write(bytes: ByteArray, offset: Int, length: Int) = output.write(bytes, offset, length)
            override fun close() = flush()
        }
        Base64.getEncoder().wrap(envelope).use { it.write(ciphertext) }
        output.write("\"}".toByteArray(Charsets.UTF_8))
    }

    private fun encryptPayload(plainText: String, passphrase: CharArray): Pair<JSONObject, ByteArray> {
        if (utf8ByteLength(plainText) > MAX_PLAINTEXT_BACKUP_BYTES) {
            throw BackupException.CapacityExceeded("Plaintext backup exceeds maximum supported size (50 MB).")
        }
        val plainBytes = plainText.toByteArray(Charsets.UTF_8)

        val salt = ByteArray(SALT_LENGTH_BYTES).apply { secureRandom.nextBytes(this) }
        val iv = ByteArray(IV_LENGTH_BYTES).apply { secureRandom.nextBytes(this) }

        val secretKey = deriveKey(passphrase, salt, ITERATIONS)

        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val cipherBytes = cipher.doFinal(plainBytes)

        val header = JSONObject().apply {
            put("format", ENCRYPTED_FORMAT)
            put("version", ENCRYPTED_VERSION)
            put("kdf", KDF_ALGORITHM)
            put("iterations", ITERATIONS)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("iv", Base64.getEncoder().encodeToString(iv))
        }
        return header to cipherBytes
    }

    private fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, KEY_LENGTH_BITS)
        try {
            val bytes = SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
            try {
                return SecretKeySpec(bytes, "AES")
            } finally {
                bytes.fill(0)
            }
        } finally {
            spec.clearPassword()
        }
    }

    fun decrypt(encryptedJson: JSONObject, passphrase: CharArray?): String {
        if (passphrase == null || passphrase.isEmpty()) {
            throw BackupException.PassphraseRequired("Passphrase is required for encrypted backup.")
        }

        val format = encryptedJson.optString("format")
        if (format != ENCRYPTED_FORMAT) {
            throw BackupException.InvalidFormat("Not an encrypted DeutschFlow backup.")
        }

        if (!encryptedJson.has("version")) {
            throw BackupException.InvalidFormat("Missing encrypted backup version.")
        }
        val version = encryptedJson.optInt("version", -1)
        if (version <= 0 || version > ENCRYPTED_VERSION) {
            throw BackupException.UnsupportedVersion("Encrypted backup version $version is not supported.")
        }

        val kdf = encryptedJson.optString("kdf", KDF_ALGORITHM)
        if (kdf != KDF_ALGORITHM) {
            throw BackupException.InvalidFormat("Unsupported KDF algorithm: $kdf")
        }

        val saltStr = encryptedJson.optString("salt")
        val ivStr = encryptedJson.optString("iv")
        val ciphertextStr = encryptedJson.optString("ciphertext")

        if (saltStr.isBlank() || ivStr.isBlank() || ciphertextStr.isBlank() || !encryptedJson.has("iterations")) {
            throw BackupException.CorruptedData("Encrypted backup is missing cryptographic fields.")
        }

        val iterations = encryptedJson.optInt("iterations", -1)
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw BackupException.InvalidFormat(
                "Invalid PBKDF2 iterations: $iterations (allowed range: $MIN_ITERATIONS..$MAX_ITERATIONS)."
            )
        }

        // Reject oversized ciphertext before decoding to prevent DoS/OOM
        val maxBase64Length = MAX_BASE64_CIPHERTEXT_LENGTH
        if (ciphertextStr.length > maxBase64Length) {
            throw BackupException.CapacityExceeded("Ciphertext exceeds maximum supported size (50 MB plaintext).")
        }

        if (saltStr.length > ((MAX_SALT_BYTES + 2) / 3) * 4 ||
            ivStr.length > ((IV_LENGTH_BYTES + 2) / 3) * 4
        ) {
            throw BackupException.CorruptedData("Invalid salt or IV length.")
        }

        val salt = try {
            Base64.getDecoder().decode(saltStr)
        } catch (e: Exception) {
            throw BackupException.CorruptedData("Invalid salt encoding: ${e.message}")
        }

        val iv = try {
            Base64.getDecoder().decode(ivStr)
        } catch (e: Exception) {
            throw BackupException.CorruptedData("Invalid IV encoding: ${e.message}")
        }

        val ciphertext = try {
            Base64.getDecoder().decode(ciphertextStr)
        } catch (e: Exception) {
            throw BackupException.CorruptedData("Invalid ciphertext encoding: ${e.message}")
        }

        if (salt.size < MIN_SALT_BYTES || salt.size > MAX_SALT_BYTES) {
            throw BackupException.CorruptedData("Invalid salt size: ${salt.size} bytes (allowed: $MIN_SALT_BYTES..$MAX_SALT_BYTES).")
        }

        if (iv.size != IV_LENGTH_BYTES) {
            throw BackupException.CorruptedData("Invalid IV size: ${iv.size} bytes (expected $IV_LENGTH_BYTES).")
        }

        if (ciphertext.isEmpty()) {
            throw BackupException.CorruptedData("Ciphertext is empty.")
        }

        if (ciphertext.size > MAX_CIPHERTEXT_BYTES) {
            throw BackupException.CapacityExceeded("Ciphertext exceeds maximum supported size (50 MB plaintext).")
        }

        try {
            val secretKey = deriveKey(passphrase, salt, iterations)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            if (plainBytes.size > MAX_PLAINTEXT_BACKUP_BYTES) {
                throw BackupException.CapacityExceeded("Decrypted backup exceeds maximum supported plaintext size (50 MB).")
            }
            return String(plainBytes, Charsets.UTF_8)
        } catch (e: AEADBadTagException) {
            throw BackupException.WrongPassphrase("Incorrect passphrase or corrupted backup.")
        } catch (e: Exception) {
            if (e is BackupException) throw e
            throw BackupException.WrongPassphrase("Decryption failed: ${e.message}")
        }
    }
}
