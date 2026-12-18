package com.sarada.myvault.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.documentfile.provider.DocumentFile
import com.sarada.myvault.security.VaultCrypto
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Local vault storage. The encrypted .pvault backup envelope remains format version 1;
 * only the on-device PIN wrapper and local metadata use version 2.
 */
class VaultRepository(private val context: Context) {
    private val privateDir = File(context.filesDir, "secure-vault")
    private val metaFile = File(privateDir, "vault.meta")
    private val dataFile = File(privateDir, "vault.data")
    private val recoveryFile = File(privateDir, "recovery.wrap")
    private val biometricFile = File(privateDir, "biometric.wrap")
    private val prefs = context.getSharedPreferences("vault_preferences", Context.MODE_PRIVATE)
    private var activeKey: ByteArray? = null
    private var cachedEntries: List<VaultEntry> = emptyList()

    companion object {
        private const val PIN_KEY_ALIAS = "myvault.pin.wrapper.v2"
        private const val LEGACY_BIOMETRIC_ALIAS = "myvault.biometric.key"
        private const val MAX_BACKUP_BYTES = 25 * 1024 * 1024
        private const val PIN_FAILURE_LIMIT = 5
    }

    init {
        if (!privateDir.exists()) privateDir.mkdirs()
    }

    private fun metadataVersion(): Int = runCatching {
        if (!metaFile.isFile) 0 else JSONObject(metaFile.readText(Charsets.UTF_8)).optInt("version")
    }.getOrDefault(0)

    fun hasPinVault(): Boolean = metadataVersion() == 2 &&
        dataFile.isFile && recoveryFile.isFile

    fun hasLegacyVault(): Boolean = metadataVersion() == 1 &&
        dataFile.isFile && recoveryFile.isFile

    fun hasVault(): Boolean = hasPinVault()

    fun createVault(pin: String, recoveryPhrase: String) {
        requirePin(pin)
        require(recoveryPhrase.length >= 16) { "Recovery phrase is too short." }
        val key = VaultCrypto.newLocalVaultKey()
        try {
            val newData = VaultCrypto.encryptLocal(VaultJson.encode(emptyList()), key)
            val newRecovery = VaultCrypto.encryptSecret(recoveryPhrase.toByteArray(Charsets.UTF_8), key)
            val newMeta = createPinMetadata(pin, key)
            replaceVaultFiles(newData, newRecovery, newMeta)
            clearLegacyBiometrics()
            activeKey?.fill(0)
            activeKey = key
            cachedEntries = emptyList()
            clearPinFailures()
        } catch (error: Exception) {
            key.fill(0)
            throw error
        }
    }

    @Synchronized
    fun unlock(pin: String): Boolean {
        if (!hasPinVault()) return false
        if (pinLockoutRemainingMillis() > 0) return false
        return try {
            requirePin(pin)
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            val key = unwrapVaultKey(pin, meta)
            val plain = VaultCrypto.decryptLocal(dataFile.readBytes(), key)
            val loaded = try {
                VaultJson.decode(plain)
            } finally {
                plain.fill(0)
            }
            activeKey?.fill(0)
            activeKey = key
            cachedEntries = loaded
            clearPinFailures()
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun changePin(currentPin: String, newPin: String) {
        requirePin(newPin)
        val active = activeKey ?: error("Unlock the vault first.")
        val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
        val verifiedKey = unwrapVaultKey(currentPin, meta)
        try {
            require(VaultCrypto.constantTimeEquals(active, verifiedKey)) {
                "Current PIN is incorrect."
            }
            val updatedMeta = createPinMetadata(newPin, active)
            atomicWrite(metaFile, updatedMeta.toByteArray(Charsets.UTF_8))
            clearPinFailures()
        } finally {
            verifiedKey.fill(0)
        }
    }

    @Synchronized
    fun entries(): List<VaultEntry> = cachedEntries.toList()

    @Synchronized
    fun save(entry: VaultEntry) {
        val key = activeKey ?: error("Vault is locked.")
        val updated = cachedEntries.toMutableList()
        val index = updated.indexOfFirst { it.id == entry.id }
        if (index >= 0) updated[index] = entry.copy(updatedAt = System.currentTimeMillis())
        else updated.add(0, entry)
        persistEntries(updated, key)
    }

    @Synchronized
    fun delete(entryId: String) {
        val key = activeKey ?: error("Vault is locked.")
        persistEntries(cachedEntries.filterNot { it.id == entryId }, key)
    }

    @Synchronized
    fun lock() {
        activeKey?.fill(0)
        activeKey = null
        cachedEntries = emptyList()
    }

    fun pinLockoutRemainingMillis(): Long =
        (prefs.getLong("pin_lockout_until", 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

    @Synchronized
    fun recordPinFailure(): Long {
        val failures = prefs.getInt("pin_failures", 0) + 1
        if (failures < PIN_FAILURE_LIMIT) {
            prefs.edit().putInt("pin_failures", failures).apply()
            return 0L
        }
        val rounds = (prefs.getInt("pin_lockout_rounds", 0) + 1).coerceAtMost(5)
        val seconds = (30L shl (rounds - 1)).coerceAtMost(600L)
        val until = System.currentTimeMillis() + seconds * 1000L
        prefs.edit()
            .putInt("pin_failures", 0)
            .putInt("pin_lockout_rounds", rounds)
            .putLong("pin_lockout_until", until)
            .apply()
        return seconds * 1000L
    }

    @Synchronized
    fun clearPinFailures() {
        prefs.edit()
            .putInt("pin_failures", 0)
            .putInt("pin_lockout_rounds", 0)
            .putLong("pin_lockout_until", 0L)
            .apply()
    }

    fun autoLockSeconds(): Int = prefs.getInt("auto_lock_seconds", 60)
    fun setAutoLockSeconds(seconds: Int) {
        require(seconds in setOf(0, 30, 60, 300, -1))
        prefs.edit().putInt("auto_lock_seconds", seconds).apply()
    }

    fun themeMode(): String = prefs.getString("theme_mode", "system") ?: "system"
    fun setThemeMode(mode: String) {
        require(mode in setOf("system", "oled", "light"))
        prefs.edit().putString("theme_mode", mode).apply()
    }

    fun clipboardClearSeconds(): Int = prefs.getInt("clipboard_clear_seconds", 30)
    fun setClipboardClearSeconds(seconds: Int) {
        require(seconds in setOf(15, 30, 60, 0))
        prefs.edit().putInt("clipboard_clear_seconds", seconds).apply()
    }

    @Synchronized
    fun backupBytes(): ByteArray {
        val key = activeKey ?: error("Vault is locked.")
        require(recoveryFile.exists()) { "Backup recovery phrase is unavailable on this device." }
        val phraseBytes = VaultCrypto.decryptSecret(recoveryFile.readBytes(), key)
        return try {
            val phrase = phraseBytes.toString(Charsets.UTF_8)
            VaultCrypto.encryptBackup(VaultJson.encode(cachedEntries), phrase)
        } finally {
            phraseBytes.fill(0)
        }
    }

    @Synchronized
    fun backupToSavedFolder(): Boolean {
        val uriString = prefs.getString("backup_tree_uri", null) ?: return false
        return try {
            backupToTree(Uri.parse(uriString))
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun backupToTree(treeUri: Uri): Boolean {
        val bytes = backupBytes()
        try {
            val tree = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            if (!tree.canWrite()) return false

            val tempName = "MyVault_Backup.pvault.tmp"
            val finalName = "MyVault_Backup.pvault"
            tree.findFile(tempName)?.delete()
            val temp = tree.createFile("application/octet-stream", tempName) ?: return false
            return try {
                context.contentResolver.openOutputStream(temp.uri, "wt")?.use {
                    it.write(bytes)
                    it.flush()
                } ?: throw IllegalStateException("Could not write backup.")

                val check = context.contentResolver.openInputStream(temp.uri)?.use {
                    readLimited(it, MAX_BACKUP_BYTES)
                } ?: throw IllegalStateException("Could not verify backup.")
                require(check.contentEquals(bytes)) { "Backup verification failed." }
                check.fill(0)

                val old = tree.findFile(finalName)
                val oldBackupName = "MyVault_Backup.previous.pvault"
                old?.let {
                    tree.findFile(oldBackupName)?.delete()
                    if (!it.renameTo(oldBackupName)) {
                        throw IllegalStateException("Could not safely replace the previous backup.")
                    }
                }
                if (!temp.renameTo(finalName)) {
                    val finalFile = tree.createFile("application/octet-stream", finalName)
                        ?: throw IllegalStateException("Could not create the backup file.")
                    context.contentResolver.openOutputStream(finalFile.uri, "wt")?.use {
                        it.write(bytes)
                        it.flush()
                    } ?: throw IllegalStateException("Could not write the final backup.")
                    val finalCheck = context.contentResolver.openInputStream(finalFile.uri)?.use {
                        readLimited(it, MAX_BACKUP_BYTES)
                    } ?: throw IllegalStateException("Could not verify the final backup.")
                    require(finalCheck.contentEquals(bytes)) { "Final backup verification failed." }
                    finalCheck.fill(0)
                    temp.delete()
                }
                tree.findFile(oldBackupName)?.delete()
                true
            } catch (_: Exception) {
                temp.delete()
                false
            }
        } finally {
            bytes.fill(0)
        }
    }

    @Synchronized
    fun rememberBackupFolder(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        prefs.edit().putString("backup_tree_uri", uri.toString()).apply()
    }

    /**
     * The backup format and the VaultJson schema are intentionally unchanged.
     * The new PIN only wraps the random local data key; it does not re-encrypt
     * or rewrite the .pvault envelope.
     */
    @Synchronized
    fun restoreBackup(backupBytes: ByteArray, recoveryPhrase: String, newPin: String) {
        requirePin(newPin)
        val plain = VaultCrypto.decryptBackup(backupBytes, recoveryPhrase)
        val importedEntries = try {
            VaultJson.decode(plain)
        } finally {
            plain.fill(0)
        }

        val key = VaultCrypto.newLocalVaultKey()
        try {
            val newData = VaultCrypto.encryptLocal(VaultJson.encode(importedEntries), key)
            val newRecovery = VaultCrypto.encryptSecret(recoveryPhrase.toByteArray(Charsets.UTF_8), key)
            val newMeta = createPinMetadata(newPin, key)
            replaceVaultFiles(newData, newRecovery, newMeta)
            clearLegacyBiometrics()
            activeKey?.fill(0)
            activeKey = key
            cachedEntries = importedEntries
            clearPinFailures()
        } catch (error: Exception) {
            key.fill(0)
            throw error
        }
    }

    private fun createPinMetadata(pin: String, vaultKey: ByteArray): String {
        val salt = VaultCrypto.randomSalt()
        val wrapped = wrapVaultKey(pin, salt, vaultKey)
        return JSONObject()
            .put("format", "MYVAULT_LOCAL_PIN")
            .put("version", 2)
            .put("pinSalt", Base64.getEncoder().encodeToString(salt))
            .put("wrappedKey", Base64.getEncoder().encodeToString(wrapped))
            .toString()
    }

    private fun wrapVaultKey(pin: String, salt: ByteArray, vaultKey: ByteArray): ByteArray {
        val wrappingKey = deriveDeviceBoundPinKey(pin, salt, createIfMissing = true)
        return try {
            val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(wrappingKey, "AES"), GCMParameterSpec(128, nonce))
            cipher.updateAAD("MYVAULT_LOCAL_PIN_V2".toByteArray(Charsets.UTF_8))
            nonce + cipher.doFinal(vaultKey)
        } finally {
            wrappingKey.fill(0)
        }
    }

    private fun unwrapVaultKey(pin: String, meta: JSONObject): ByteArray {
        require(meta.optInt("version") == 2) { "This vault needs backup recovery before PIN unlock." }
        val salt = Base64.getDecoder().decode(meta.getString("pinSalt"))
        val wrapped = Base64.getDecoder().decode(meta.getString("wrappedKey"))
        require(salt.size == 16 && wrapped.size == 12 + 64 + 16) { "PIN data is damaged." }
        val wrappingKey = deriveDeviceBoundPinKey(pin, salt, createIfMissing = false)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(wrappingKey, "AES"), GCMParameterSpec(128, wrapped.copyOfRange(0, 12)))
            cipher.updateAAD("MYVAULT_LOCAL_PIN_V2".toByteArray(Charsets.UTF_8))
            return cipher.doFinal(wrapped.copyOfRange(12, wrapped.size)).also {
                require(it.size == 64) { "Invalid vault key." }
            }
        } finally {
            wrappingKey.fill(0)
        }
    }

    private fun deriveDeviceBoundPinKey(pin: String, salt: ByteArray, createIfMissing: Boolean): ByteArray {
        requirePin(pin)
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(PIN_KEY_ALIAS, null) as? SecretKey
        val keystoreKey = existing ?: run {
            check(createIfMissing) { "This device's PIN key is unavailable. Restore from your encrypted backup." }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(PIN_KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .build()
            )
            generator.generateKey()
        }
        val pinMaterial = VaultCrypto.derivePinMaterial(pin, salt)
        return try {
            val input = "MYVAULT_PIN_WRAP_V2".toByteArray(Charsets.UTF_8) + pinMaterial
            try {
                Mac.getInstance("HmacSHA256").run {
                    init(keystoreKey)
                    doFinal(input)
                }
            } finally {
                input.fill(0)
            }
        } finally {
            pinMaterial.fill(0)
        }
    }

    private fun requirePin(pin: String) {
        require(pin.length == 4 && pin.all { it in '0'..'9' }) {
            "PIN must contain exactly four digits."
        }
    }

    private fun clearLegacyBiometrics() {
        biometricFile.delete()
        prefs.edit().remove("biometric_enabled").apply()
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(LEGACY_BIOMETRIC_ALIAS)) store.deleteEntry(LEGACY_BIOMETRIC_ALIAS)
        }
    }

    private fun replaceVaultFiles(newData: ByteArray, newRecovery: ByteArray, newMeta: String) {
        val oldMeta = if (metaFile.exists()) metaFile.readBytes() else null
        val oldData = if (dataFile.exists()) dataFile.readBytes() else null
        val oldRecovery = if (recoveryFile.exists()) recoveryFile.readBytes() else null
        try {
            atomicWrite(dataFile, newData)
            atomicWrite(recoveryFile, newRecovery)
            atomicWrite(metaFile, newMeta.toByteArray(Charsets.UTF_8))
        } catch (error: Exception) {
            runCatching {
                if (oldData != null) atomicWrite(dataFile, oldData) else dataFile.delete()
                if (oldRecovery != null) atomicWrite(recoveryFile, oldRecovery) else recoveryFile.delete()
                if (oldMeta != null) atomicWrite(metaFile, oldMeta) else metaFile.delete()
            }
            throw error
        } finally {
            oldMeta?.fill(0)
            oldData?.fill(0)
            oldRecovery?.fill(0)
        }
    }

    @Synchronized
    private fun persistEntries(entries: List<VaultEntry>, key: ByteArray) {
        val json = VaultJson.encode(entries)
        try {
            atomicWrite(dataFile, VaultCrypto.encryptLocal(json, key))
            cachedEntries = entries
        } finally {
            json.fill(0)
        }
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.outputStream().use {
            it.write(bytes)
            it.fd.sync()
        }
        if (!temp.renameTo(target)) {
            val backup = File(target.parentFile, target.name + ".old")
            if (target.exists()) {
                backup.delete()
                if (!target.renameTo(backup)) {
                    temp.delete()
                    error("Could not safely stage secure vault data.")
                }
            }
            if (!temp.renameTo(target)) {
                if (backup.exists()) backup.renameTo(target)
                error("Could not replace secure vault data.")
            }
            backup.delete()
        }
    }

    private fun readLimited(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        input.use {
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Backup file is too large." }
                output.write(buffer, 0, count)
            }
        }
        buffer.fill(0)
        return output.toByteArray()
    }
}
