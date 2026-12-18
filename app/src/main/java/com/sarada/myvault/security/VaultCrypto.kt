package com.sarada.myvault.security

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object VaultCrypto {
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val DERIVED_KEY_BYTES = 64
    private const val AES_KEY_BYTES = 32
    private const val MEMORY_KIB = 65_536
    private const val ITERATIONS = 3
    private const val PARALLELISM = 1
    private const val BACKUP_AAD = "MYVAULT_BACKUP_V1"
    private const val LOCAL_AAD = "MYVAULT_LOCAL_V1"
    private const val SECRET_AAD = "MYVAULT_RECOVERY_SECRET_V1"
    private val random = SecureRandom()

    fun randomSalt(): ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes)

    /**
     * Derives PIN material for a per-installation Keystore wrapper.
     * The returned bytes are never stored; Android Keystore HMAC makes offline PIN
     * verification from copied app files impractical.
     */
    fun derivePinMaterial(pin: String, salt: ByteArray): ByteArray {
        require(pin.length == 4 && pin.all { it in '0'..'9' }) {
            "PIN must contain exactly four digits."
        }
        require(salt.size == SALT_BYTES) { "Invalid PIN salt." }
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(16_384)
            .withIterations(2)
            .withParallelism(1)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(parameters)
        val chars = pin.toCharArray()
        return try {
            ByteArray(32).also { generator.generateBytes(chars, it) }
        } finally {
            chars.fill('\\u0000')
        }
    }

    fun newLocalVaultKey(): ByteArray = ByteArray(DERIVED_KEY_BYTES).also(random::nextBytes)

    fun newRecoveryPhrase(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun deriveKey(passphrase: String, salt: ByteArray): ByteArray {
        require(passphrase.length >= 10) { "Use a password with at least 10 characters." }
        require(salt.size == SALT_BYTES) { "Invalid salt." }
        val parameters = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withSalt(salt)
            .withMemoryAsKB(MEMORY_KIB)
            .withIterations(ITERATIONS)
            .withParallelism(PARALLELISM)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(parameters)
        return ByteArray(DERIVED_KEY_BYTES).also { generator.generateBytes(passphrase.toCharArray(), it) }
    }

    fun verifier(key: ByteArray): ByteArray {
        require(key.size == DERIVED_KEY_BYTES) { "Invalid derived key material." }
        val verifierKey = key.copyOfRange(AES_KEY_BYTES, DERIVED_KEY_BYTES)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(verifierKey, "HmacSHA256"))
        return mac.doFinal("MYVAULT_MASTER_CHECK_V1".toByteArray(Charsets.UTF_8))
    }

    fun constantTimeEquals(first: ByteArray, second: ByteArray): Boolean =
        MessageDigest.isEqual(first, second)

    fun encryptLocal(plain: ByteArray, key: ByteArray): ByteArray =
        encryptRaw(plain, aesKey(key), LOCAL_AAD.toByteArray(Charsets.UTF_8))

    fun decryptLocal(blob: ByteArray, key: ByteArray): ByteArray =
        decryptRaw(blob, aesKey(key), LOCAL_AAD.toByteArray(Charsets.UTF_8))

    fun encryptSecret(plain: ByteArray, key: ByteArray): ByteArray =
        encryptRaw(plain, aesKey(key), SECRET_AAD.toByteArray(Charsets.UTF_8))

    fun decryptSecret(blob: ByteArray, key: ByteArray): ByteArray =
        decryptRaw(blob, aesKey(key), SECRET_AAD.toByteArray(Charsets.UTF_8))

    fun encryptBackup(plain: ByteArray, recoveryPhrase: String): ByteArray {
        val salt = randomSalt()
        val key = deriveKey(recoveryPhrase, salt)
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey(key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(BACKUP_AAD.toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(plain)
        return JSONObject()
            .put("format", "MYVAULT_PVAULT")
            .put("version", 1)
            .put("kdf", "Argon2id")
            .put("memoryKiB", MEMORY_KIB)
            .put("iterations", ITERATIONS)
            .put("parallelism", PARALLELISM)
            .put("salt", Base64.getEncoder().encodeToString(salt))
            .put("nonce", Base64.getEncoder().encodeToString(nonce))
            .put("ciphertext", Base64.getEncoder().encodeToString(ciphertext))
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    fun decryptBackup(blob: ByteArray, recoveryPhrase: String): ByteArray {
        require(blob.size in 64..(25 * 1024 * 1024)) { "Invalid backup file size." }
        val envelope = JSONObject(blob.toString(Charsets.UTF_8))
        require(envelope.optString("format") == "MYVAULT_PVAULT") { "This is not a MY VAULT backup." }
        require(envelope.optInt("version") == 1) { "Unsupported backup version." }
        require(envelope.optString("kdf") == "Argon2id") { "Unsupported backup key derivation." }
        // Parameters are fixed by the format. Never trust attacker-controlled KDF cost values.
        val salt = Base64.getDecoder().decode(envelope.getString("salt"))
        val nonce = Base64.getDecoder().decode(envelope.getString("nonce"))
        val ciphertext = Base64.getDecoder().decode(envelope.getString("ciphertext"))
        require(salt.size == SALT_BYTES && nonce.size == NONCE_BYTES) { "Invalid backup metadata." }
        require(ciphertext.size <= 20 * 1024 * 1024) { "Backup payload is too large." }
        val key = deriveKey(recoveryPhrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(aesKey(key), "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(BACKUP_AAD.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(ciphertext)
    }

    private fun aesKey(derivedKey: ByteArray): ByteArray {
        require(derivedKey.size == DERIVED_KEY_BYTES) { "Invalid derived key material." }
        return derivedKey.copyOfRange(0, AES_KEY_BYTES)
    }

    private fun encryptRaw(plain: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        require(key.size == AES_KEY_BYTES) { "Invalid AES key." }
        val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plain)
        return nonce + encrypted
    }

    private fun decryptRaw(blob: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        require(blob.size >= NONCE_BYTES + 16) { "Encrypted data is incomplete." }
        require(key.size == AES_KEY_BYTES) { "Invalid AES key." }
        val nonce = blob.copyOfRange(0, NONCE_BYTES)
        val encrypted = blob.copyOfRange(NONCE_BYTES, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return cipher.doFinal(encrypted)
    }
}
