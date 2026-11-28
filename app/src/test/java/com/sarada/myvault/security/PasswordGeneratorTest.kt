package com.sarada.myvault.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {
    @Test
    fun defaultPasswordUsesRequestedPattern() {
        repeat(100) {
            val password = PasswordGenerator.generate()
            assertEquals(12, password.length)
            assertTrue(password[0] in "@#$%&*!?_+-=")
            assertTrue(password[1].isUpperCase())
            assertTrue(password[2].isLowerCase())
            assertTrue(password[3].isDigit())
        }
    }

    @Test
    fun supportsConfiguredLength() {
        assertEquals(8, PasswordGenerator.generate(8).length)
        assertEquals(32, PasswordGenerator.generate(32).length)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTooShortPassword() {
        PasswordGenerator.generate(7)
    }
}
