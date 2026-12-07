package com.example.data.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class EncryptionScheme {
    NONE,
    HARDWARE_KEYSTORE,
    PASSPHRASE_PBKDF2
}

data class EncryptionMetadata(
    val scheme: EncryptionScheme,
    val originalExtension: String = ""
)

/**
 * Real AES-256-GCM encryption engine supporting both Android Keystore hardware-backed keys
 * and portable PBKDF2-HMAC-SHA256 passphrase-derived keys.
 */
class CryptoManager {

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "priyansh_vault_master_key_v1"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val IV_BYTES = 12
        private const val SALT_BYTES = 16
        private const val PBKDF2_ITERATIONS = 120_000
        private const val AES_KEY_BITS = 256

        private val MAGIC_KEYSTORE = "PFMK1".toByteArray(Charsets.US_ASCII)
        private val MAGIC_PASSPHRASE = "PFMP1".toByteArray(Charsets.US_ASCII)
        const val VAULT_EXTENSION = ".pfmenc"
    }

    private val secureRandom = SecureRandom()

    private fun getOrCreateKeystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existingKey = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existingKey != null) return existingKey

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(AES_KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    private fun deriveKeyFromPassphrase(passphrase: CharArray, salt: ByteArray): SecretKey {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase, salt, PBKDF2_ITERATIONS, AES_KEY_BITS)
        val encoded = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(encoded, "AES")
    }

    fun inspectEncryptedFile(file: File): EncryptionScheme {
        if (!file.exists() || !file.isFile || file.length() < 5) return EncryptionScheme.NONE
        val header = ByteArray(5)
        file.inputStream().use { input ->
            val read = input.read(header)
            if (read < 5) return EncryptionScheme.NONE
        }
        return when {
            header.contentEquals(MAGIC_KEYSTORE) -> EncryptionScheme.HARDWARE_KEYSTORE
            header.contentEquals(MAGIC_PASSPHRASE) -> EncryptionScheme.PASSPHRASE_PBKDF2
            else -> EncryptionScheme.NONE
        }
    }

    fun inspectBytes(bytes: ByteArray): EncryptionScheme {
        if (bytes.size < 5) return EncryptionScheme.NONE
        val header = bytes.copyOfRange(0, 5)
        return when {
            header.contentEquals(MAGIC_KEYSTORE) -> EncryptionScheme.HARDWARE_KEYSTORE
            header.contentEquals(MAGIC_PASSPHRASE) -> EncryptionScheme.PASSPHRASE_PBKDF2
            else -> EncryptionScheme.NONE
        }
    }

    fun encryptBytesWithKeystore(plainBytes: ByteArray): ByteArray {
        val key = getOrCreateKeystoreKey()
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainBytes)

        val out = ByteArrayOutputStream(MAGIC_KEYSTORE.size + 1 + iv.size + ciphertext.size)
        out.write(MAGIC_KEYSTORE)
        out.write(iv.size)
        out.write(iv)
        out.write(ciphertext)
        return out.toByteArray()
    }

    fun encryptBytesWithPassphrase(plainBytes: ByteArray, passphrase: String): ByteArray {
        require(passphrase.length >= 4) { "Passphrase must be at least 4 characters." }
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveKeyFromPassphrase(passphrase.toCharArray(), salt)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plainBytes)

        val out = ByteArrayOutputStream(MAGIC_PASSPHRASE.size + SALT_BYTES + IV_BYTES + ciphertext.size)
        out.write(MAGIC_PASSPHRASE)
        out.write(salt)
        out.write(iv)
        out.write(ciphertext)
        return out.toByteArray()
    }

    fun decryptBytes(encryptedBytes: ByteArray, passphrase: String? = null): ByteArray {
        val scheme = inspectBytes(encryptedBytes)
        return when (scheme) {
            EncryptionScheme.HARDWARE_KEYSTORE -> {
                val ivLen = encryptedBytes[5].toInt() and 0xFF
                require(encryptedBytes.size > 6 + ivLen) { "Corrupted keystore-encrypted payload." }
                val iv = encryptedBytes.copyOfRange(6, 6 + ivLen)
                val ciphertext = encryptedBytes.copyOfRange(6 + ivLen, encryptedBytes.size)
                val key = getOrCreateKeystoreKey()
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(ciphertext)
            }
            EncryptionScheme.PASSPHRASE_PBKDF2 -> {
                require(!passphrase.isNullOrEmpty()) { "Passphrase required to decrypt this file." }
                val minLen = 5 + SALT_BYTES + IV_BYTES + 16
                require(encryptedBytes.size >= minLen) { "Corrupted passphrase-encrypted payload." }
                val salt = encryptedBytes.copyOfRange(5, 5 + SALT_BYTES)
                val iv = encryptedBytes.copyOfRange(5 + SALT_BYTES, 5 + SALT_BYTES + IV_BYTES)
                val ciphertext = encryptedBytes.copyOfRange(5 + SALT_BYTES + IV_BYTES, encryptedBytes.size)
                val key = deriveKeyFromPassphrase(passphrase.toCharArray(), salt)
                val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                cipher.doFinal(ciphertext)
            }
            EncryptionScheme.NONE -> encryptedBytes
        }
    }

    fun encryptFile(sourceFile: File, targetEncryptedFile: File, passphrase: String? = null) {
        val plain = sourceFile.readBytes()
        val encrypted = if (passphrase.isNullOrBlank()) {
            encryptBytesWithKeystore(plain)
        } else {
            encryptBytesWithPassphrase(plain, passphrase)
        }
        targetEncryptedFile.parentFile?.mkdirs()
        targetEncryptedFile.writeBytes(encrypted)
    }

    fun decryptFile(encryptedFile: File, targetPlainFile: File, passphrase: String? = null) {
        val encrypted = encryptedFile.readBytes()
        val decrypted = decryptBytes(encrypted, passphrase)
        targetPlainFile.parentFile?.mkdirs()
        targetPlainFile.writeBytes(decrypted)
    }

    fun computeSha256(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        return file.inputStream().use { computeDigest(it, "SHA-256") }
    }

    fun computeMd5(file: File): String {
        if (!file.exists() || !file.isFile) return ""
        return file.inputStream().use { computeDigest(it, "MD5") }
    }

    fun computeSha256Bytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun computeDigest(input: InputStream, algorithm: String): String {
        val md = MessageDigest.getInstance(algorithm)
        val buffer = ByteArray(8192)
        var bytesRead = input.read(buffer)
        while (bytesRead != -1) {
            md.update(buffer, 0, bytesRead)
            bytesRead = input.read(buffer)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun createPinHash(pin: String): Pair<String, String> {
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val hash = hashPinBytes(pin.toCharArray(), salt)
        return hash.toHex() to salt.toHex()
    }

    fun verifyPin(pin: String, storedHashHex: String, storedSaltHex: String): Boolean {
        if (storedHashHex.isBlank() || storedSaltHex.isBlank()) return false
        val salt = storedSaltHex.hexToBytes()
        val expected = storedHashHex.hexToBytes()
        val actual = hashPinBytes(pin.toCharArray(), salt)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun hashPinBytes(pin: CharArray, salt: ByteArray): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(pin, salt, 60_000, 256)
        val encoded = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return encoded
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun String.hexToBytes(): ByteArray {
        val clean = trim()
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }
}
