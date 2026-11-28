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
import java.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

class VaultRepository(private val context: Context) {
    private val privateDir = File(context.filesDir, "secure-vault")
    private val metaFile = File(privateDir, "vault.meta")
    private val dataFile = File(privateDir, "vault.data")
    private val recoveryFile = File(privateDir, "recovery.wrap")
    private val biometricFile = File(privateDir, "biometric.wrap")
    private val biometricAlias = "myvault.biometric.key"
    private val prefs = context.getSharedPreferences("vault_preferences", Context.MODE_PRIVATE)
    private var activeKey: ByteArray? = null
    private var cachedEntries: List<VaultEntry> = emptyList()

    init {
        if (!privateDir.exists()) privateDir.mkdirs()
    }

    fun hasVault(): Boolean = metaFile.exists() && dataFile.exists() && recoveryFile.exists()

    @Synchronized
    fun createVault(masterPassword: String, recoveryPhrase: String) {
        require(masterPassword.length >= 10) { "Master password must contain at least 10 characters." }
        require(recoveryPhrase.length >= 16) { "Recovery phrase is too short." }
        val salt = VaultCrypto.randomSalt()
        val key = VaultCrypto.deriveKey(masterPassword, salt)
        val meta = JSONObject()
            .put("version", 1)
            .put("salt", Base64.getEncoder().encodeToString(salt))
            .put("verifier", Base64.getEncoder().encodeToString(VaultCrypto.verifier(key)))
        atomicWrite(metaFile, meta.toString().toByteArray(Charsets.UTF_8))
        atomicWrite(dataFile, VaultCrypto.encryptLocal(VaultJson.encode(emptyList()), key))
        atomicWrite(recoveryFile, VaultCrypto.encryptSecret(recoveryPhrase.toByteArray(Charsets.UTF_8), key))
        activeKey?.fill(0)
        activeKey = key
        cachedEntries = emptyList()
    }

    @Synchronized
    fun unlock(masterPassword: String): Boolean {
        if (!hasVault()) return false
        return try {
            val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
            require(meta.optInt("version") == 1) { "Unsupported vault version." }
            val salt = Base64.getDecoder().decode(meta.getString("salt"))
            val expected = Base64.getDecoder().decode(meta.getString("verifier"))
            val key = VaultCrypto.deriveKey(masterPassword, salt)
            if (!VaultCrypto.constantTimeEquals(expected, VaultCrypto.verifier(key))) {
                key.fill(0)
                return false
            }
            val plain = VaultCrypto.decryptLocal(dataFile.readBytes(), key)
            val loaded = VaultJson.decode(plain)
            activeKey?.fill(0)
            activeKey = key
            cachedEntries = loaded
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun entries(): List<VaultEntry> = cachedEntries.toList()

    @Synchronized
    fun save(entry: VaultEntry) {
        val key = activeKey ?: error("Vault is locked.")
        val index = cachedEntries.indexOfFirst { it.id == entry.id }
        val updated = cachedEntries.toMutableList()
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
    fun changeMasterPassword(currentPassword: String, newPassword: String) {
        require(newPassword.length >= 10) { "New master password must contain at least 10 characters." }
        val oldMetaBytes = metaFile.readBytes()
        val oldDataBytes = dataFile.readBytes()
        val oldRecoveryBytes = recoveryFile.readBytes()
        val oldMeta = JSONObject(oldMetaBytes.toString(Charsets.UTF_8))
        val oldSalt = Base64.getDecoder().decode(oldMeta.getString("salt"))
        val expected = Base64.getDecoder().decode(oldMeta.getString("verifier"))
        val oldKey = VaultCrypto.deriveKey(currentPassword, oldSalt)
        require(VaultCrypto.constantTimeEquals(expected, VaultCrypto.verifier(oldKey))) {
            "Current master password is incorrect."
        }
        val plainData = VaultCrypto.decryptLocal(oldDataBytes, oldKey)
        val recoveryPhrase = VaultCrypto.decryptSecret(oldRecoveryBytes, oldKey)
        val newSalt = VaultCrypto.randomSalt()
        val newKey = VaultCrypto.deriveKey(newPassword, newSalt)
        val newMeta = JSONObject()
            .put("version", 1)
            .put("salt", Base64.getEncoder().encodeToString(newSalt))
            .put("verifier", Base64.getEncoder().encodeToString(VaultCrypto.verifier(newKey)))
            .toString().toByteArray(Charsets.UTF_8)
        try {
            atomicWrite(dataFile, VaultCrypto.encryptLocal(plainData, newKey))
            atomicWrite(recoveryFile, VaultCrypto.encryptSecret(recoveryPhrase, newKey))
            atomicWrite(metaFile, newMeta)
        } catch (error: Exception) {
            // Best-effort rollback if any file replacement fails mid-transaction.
            atomicWrite(dataFile, oldDataBytes)
            atomicWrite(recoveryFile, oldRecoveryBytes)
            atomicWrite(metaFile, oldMetaBytes)
            newKey.fill(0)
            throw error
        } finally {
            oldKey.fill(0)
            recoveryPhrase.fill(0)
        }
        disableBiometric()
        activeKey?.fill(0)
        activeKey = newKey
        // Existing recovery phrase remains valid; regenerate the external backup using it.
        backupToSavedFolder()
    }

    fun biometricEnabled(): Boolean = biometricFile.exists() && prefs.getBoolean("biometric_enabled", false)

    @Synchronized
    fun prepareBiometricSetupCipher(): Cipher {
        check(activeKey != null) { "Unlock the vault before enabling fingerprint access." }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(biometricAlias)) store.deleteEntry(biometricAlias)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(
            biometricAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationValidityDurationSeconds(-1)
            .setInvalidatedByBiometricEnrollment(true)
            .build()
        generator.init(spec)
        generator.generateKey()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, store.getKey(biometricAlias, null))
        }
    }

    @Synchronized
    fun finishBiometricSetup(cipher: Cipher) {
        val key = activeKey ?: error("Vault is locked.")
        val encrypted = cipher.doFinal(key)
        val iv = cipher.iv ?: error("Biometric encryption did not return an IV.")
        require(iv.size == 12) { "Unexpected biometric IV." }
        atomicWrite(biometricFile, iv + encrypted)
        prefs.edit().putBoolean("biometric_enabled", true).apply()
    }

    @Synchronized
    fun prepareBiometricUnlockCipher(): Cipher {
        check(biometricEnabled()) { "Fingerprint unlock is not enabled." }
        val blob = biometricFile.readBytes()
        require(blob.size > 28) { "Biometric key data is damaged." }
        val iv = blob.copyOfRange(0, 12)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = store.getKey(biometricAlias, null) ?: error("Biometric key is unavailable. Unlock with your master password.")
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        }
    }

    @Synchronized
    fun unlockWithBiometric(cipher: Cipher): Boolean {
        return try {
            val blob = biometricFile.readBytes()
            val key = cipher.doFinal(blob.copyOfRange(12, blob.size))
            require(key.size == 64)
            val plain = VaultCrypto.decryptLocal(dataFile.readBytes(), key)
            val loaded = VaultJson.decode(plain)
            activeKey?.fill(0)
            activeKey = key
            cachedEntries = loaded
            true
        } catch (_: Exception) {
            false
        }
    }

    @Synchronized
    fun disableBiometric() {
        biometricFile.delete()
        prefs.edit().putBoolean("biometric_enabled", false).apply()
        runCatching {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (store.containsAlias(biometricAlias)) store.deleteEntry(biometricAlias)
        }
    }

    @Synchronized
    fun lock() {
        activeKey?.fill(0)
        activeKey = null
        cachedEntries = emptyList()
    }

    @Synchronized
    fun backupBytes(): ByteArray {
        val key = activeKey ?: error("Vault is locked.")
        require(recoveryFile.exists()) { "Backup recovery phrase is unavailable on this device." }
        val phraseBytes = VaultCrypto.decryptSecret(recoveryFile.readBytes(), key)
        val phrase = phraseBytes.toString(Charsets.UTF_8)
        return try {
            VaultCrypto.encryptBackup(VaultJson.encode(cachedEntries), phrase)
        } finally {
            phraseBytes.fill(0)
        }
    }

    @Synchronized
    fun backupToSavedFolder(): Boolean {
        val uriString = prefs.getString("backup_tree_uri", null) ?: return false
        return try { backupToTree(Uri.parse(uriString)) } catch (_: Exception) { false }
    }

    @Synchronized
    fun backupToTree(treeUri: Uri): Boolean {
        val bytes = backupBytes()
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
            val check = context.contentResolver.openInputStream(temp.uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not verify backup.")
            require(check.contentEquals(bytes)) { "Backup verification failed." }

            val old = tree.findFile(finalName)
            val oldBackupName = "MyVault_Backup.previous.pvault"
            old?.let {
                tree.findFile(oldBackupName)?.delete()
                if (!it.renameTo(oldBackupName)) {
                    // Keep the existing valid backup if the provider cannot rename safely.
                    throw IllegalStateException("Could not safely replace the previous backup.")
                }
            }
            if (!temp.renameTo(finalName)) {
                val finalFile = tree.createFile("application/octet-stream", finalName)
                    ?: throw IllegalStateException("Could not create the backup file.")
                context.contentResolver.openOutputStream(finalFile.uri, "wt")?.use { it.write(bytes) }
                    ?: throw IllegalStateException("Could not write the final backup.")
                val finalCheck = context.contentResolver.openInputStream(finalFile.uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("Could not verify the final backup.")
                require(finalCheck.contentEquals(bytes)) { "Final backup verification failed." }
                temp.delete()
            }
            // Keep only the current backup after its replacement has been verified.
            tree.findFile(oldBackupName)?.delete()
            true
        } catch (_: Exception) {
            temp.delete()
            // A previously verified backup is retained as .previous if the provider supports rename.
            false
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

    @Synchronized
    fun restoreBackup(backupBytes: ByteArray, recoveryPhrase: String, newMasterPassword: String) {
        require(newMasterPassword.length >= 10) { "Master password must contain at least 10 characters." }
        val plain = VaultCrypto.decryptBackup(backupBytes, recoveryPhrase)
        val importedEntries = VaultJson.decode(plain)
        // Build the complete replacement before touching existing local vault files.
        val salt = VaultCrypto.randomSalt()
        val key = VaultCrypto.deriveKey(newMasterPassword, salt)
        val newMeta = JSONObject()
            .put("version", 1)
            .put("salt", Base64.getEncoder().encodeToString(salt))
            .put("verifier", Base64.getEncoder().encodeToString(VaultCrypto.verifier(key)))
            .toString().toByteArray(Charsets.UTF_8)
        val newData = VaultCrypto.encryptLocal(VaultJson.encode(importedEntries), key)
        val newRecovery = VaultCrypto.encryptSecret(recoveryPhrase.toByteArray(Charsets.UTF_8), key)
        val oldMeta = if (metaFile.exists()) metaFile.readBytes() else null
        val oldData = if (dataFile.exists()) dataFile.readBytes() else null
        val oldRecovery = if (recoveryFile.exists()) recoveryFile.readBytes() else null
        try {
            atomicWrite(dataFile, newData)
            atomicWrite(recoveryFile, newRecovery)
            atomicWrite(metaFile, newMeta)
        } catch (error: Exception) {
            if (oldData != null) atomicWrite(dataFile, oldData) else dataFile.delete()
            if (oldRecovery != null) atomicWrite(recoveryFile, oldRecovery) else recoveryFile.delete()
            if (oldMeta != null) atomicWrite(metaFile, oldMeta) else metaFile.delete()
            key.fill(0)
            throw error
        }
        disableBiometric()
        activeKey?.fill(0)
        activeKey = key
        cachedEntries = importedEntries
    }

    @Synchronized
    private fun persistEntries(entries: List<VaultEntry>, key: ByteArray) {
        val encrypted = VaultCrypto.encryptLocal(VaultJson.encode(entries), key)
        atomicWrite(dataFile, encrypted)
        cachedEntries = entries
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.outputStream().use { it.write(bytes); it.fd.sync() }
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
}
