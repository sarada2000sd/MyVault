package com.sarada.myvault.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class VaultCryptoTest {
    private val phrase = "a9b6c3d1e8f204756a9b6c3d1e8f204756a9b6c3d1e8f204756a9b6c3d1e8f2047"

    @Test
    fun pinMaterialIsStableForSamePinAndSaltButChangesForDifferentPin() {
        val salt = VaultCrypto.randomSalt()
        val first = VaultCrypto.derivePinMaterial("4827", salt)
        val second = VaultCrypto.derivePinMaterial("4827", salt)
        val other = VaultCrypto.derivePinMaterial("4828", salt)
        assertArrayEquals(first, second)
        org.junit.Assert.assertNotEquals(first.toList(), other.toList())
        assertEquals(32, first.size)
    }

    @Test
    fun backupRoundTripWorks() {
        val original = "MY VAULT test payload with bank credentials".toByteArray()
        val encrypted = VaultCrypto.encryptBackup(original, phrase)
        assertNotEquals(String(original), String(encrypted))
        val envelope = org.json.JSONObject(String(encrypted))
        org.junit.Assert.assertEquals("MYVAULT_PVAULT", envelope.getString("format"))
        org.junit.Assert.assertEquals(1, envelope.getInt("version"))
        org.junit.Assert.assertEquals("Argon2id", envelope.getString("kdf"))
        assertArrayEquals(original, VaultCrypto.decryptBackup(encrypted, phrase))
    }

    @Test
    fun backupUsesFreshSaltAndNonceEachTime() {
        val original = "same payload".toByteArray()
        val first = VaultCrypto.encryptBackup(original, phrase)
        val second = VaultCrypto.encryptBackup(original, phrase)
        assertNotEquals(String(first), String(second))
    }

    @Test
    fun wrongRecoveryPhraseIsRejected() {
        val encrypted = VaultCrypto.encryptBackup("private".toByteArray(), phrase)
        assertThrows(Exception::class.java) {
            VaultCrypto.decryptBackup(encrypted, "this is the wrong recovery phrase")
        }
    }

    @Test
    fun tamperedBackupIsRejected() {
        val encrypted = VaultCrypto.encryptBackup("private".toByteArray(), phrase)
        encrypted[encrypted.lastIndex - 3] = (encrypted[encrypted.lastIndex - 3].toInt() xor 1).toByte()
        assertThrows(Exception::class.java) {
            VaultCrypto.decryptBackup(encrypted, phrase)
        }
    }

    @Test
    fun localEncryptionRejectsTampering() {
        val key = VaultCrypto.deriveKey("correct horse battery staple", VaultCrypto.randomSalt())
        val encrypted = VaultCrypto.encryptLocal("vault".toByteArray(), key)
        assertArrayEquals("vault".toByteArray(), VaultCrypto.decryptLocal(encrypted, key))
        encrypted[encrypted.lastIndex] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { VaultCrypto.decryptLocal(encrypted, key) }
    }
}
