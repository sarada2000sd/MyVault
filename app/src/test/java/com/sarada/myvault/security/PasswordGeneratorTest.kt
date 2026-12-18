package com.sarada.myvault.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {
    @Test
    fun generatesExactlyTheRequestedCharacterCounts() {
        val options = PasswordOptions(
            uppercaseCount = 3,
            lowercaseCount = 7,
            numberCount = 4,
            symbolCount = 2,
            symbols = "@#"
        )
        repeat(100) {
            val password = PasswordGenerator.generate(options)
            assertEquals(16, password.length)
            assertEquals(3, password.count { it in "ABCDEFGHJKLMNPQRSTUVWXYZ" })
            assertEquals(7, password.count { it in "abcdefghijkmnopqrstuvwxyz" })
            assertEquals(4, password.count { it in "23456789" })
            assertEquals(2, password.count { it in "@#" })
        }
    }

    @Test
    fun supportsSymbolsAndCanExcludeAmbiguousCharacters() {
        val options = PasswordOptions(0, 8, 0, 2, symbols = "!_", excludeAmbiguous = true)
        repeat(50) {
            val password = PasswordGenerator.generate(options)
            assertEquals(10, password.length)
            assertTrue(password.all { it !in "0O1lI" })
            assertTrue(password.count { it in "!_" } == 2)
        }
    }

    @Test
    fun zeroCountsAreAllowedForDisabledCharacterTypes() {
        val password = PasswordGenerator.generate(
            PasswordOptions(0, 8, 0, 0, symbolCount = 0)
        )
        assertEquals(8, password.length)
        assertTrue(password.all { it.isLowerCase() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPasswordsShorterThanFourCharacters() {
        PasswordGenerator.generate(PasswordOptions(1, 1, 1, 0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPasswordsLongerThan64Characters() {
        PasswordGenerator.generate(PasswordOptions(16, 16, 16, 17))
    }

    @Test(expected = IllegalArgumentException::class)
    fun requiresSymbolsWhenSymbolCountIsPositive() {
        PasswordGenerator.generate(PasswordOptions(0, 8, 0, 2, symbols = ""))
    }
}
