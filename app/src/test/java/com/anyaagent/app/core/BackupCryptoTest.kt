package com.anyaagent.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupCryptoTest {

    @Test
    fun roundTripWithTheRightPassphrase() {
        val plain = """{"userNote":"mera naam Rohan hai","recipes":[]}"""
        val file = BackupCrypto.encrypt(plain, "mera-pass-123")
        assertEquals(plain, BackupCrypto.decrypt(file, "mera-pass-123"))
    }

    @Test
    fun wrongPassphraseGivesNull() {
        val file = BackupCrypto.encrypt("secret", "sahi-pass")
        assertNull(BackupCrypto.decrypt(file, "galat-pass"))
    }

    @Test
    fun theSameTextEncryptsDifferentlyEachTime() {
        // A fresh salt and iv every time, so two backups of the same settings differ.
        val a = BackupCrypto.encrypt("same", "pass-1234")
        val b = BackupCrypto.encrypt("same", "pass-1234")
        assertNotEquals(a, b)
    }

    @Test
    fun aFileThatIsNotABackupGivesNull() {
        assertNull(BackupCrypto.decrypt("hello world", "pass-1234"))
        assertNull(BackupCrypto.decrypt("", "pass-1234"))
        assertNull(BackupCrypto.decrypt("ANYABAK1\nnot-base64", "pass-1234"))
    }
}
