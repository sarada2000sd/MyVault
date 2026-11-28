package com.sarada.myvault.security

import java.security.SecureRandom

object PasswordGenerator {
    private val random = SecureRandom()
    private const val SPECIAL = "@#$%&*!?_+-="
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "23456789"
    private val ALL = SPECIAL + UPPER + LOWER + DIGITS

    /**
     * Generates the default MY VAULT pattern: special, uppercase, lowercase, digit,
     * then a cryptographically-random mix. No type prompt is required.
     */
    fun generate(length: Int = 12): String {
        require(length in 8..32) { "Password length must be between 8 and 32 characters." }
        val chars = ArrayList<Char>(length)
        chars += SPECIAL[random.nextInt(SPECIAL.length)]
        chars += UPPER[random.nextInt(UPPER.length)]
        chars += LOWER[random.nextInt(LOWER.length)]
        chars += DIGITS[random.nextInt(DIGITS.length)]
        while (chars.size < length) chars += ALL[random.nextInt(ALL.length)]
        // Shuffle the tail only; first four positions preserve the requested familiar pattern.
        for (i in chars.lastIndex downTo 5) {
            val j = 4 + random.nextInt(i - 3)
            val temp = chars[i]
            chars[i] = chars[j]
            chars[j] = temp
        }
        return chars.joinToString("")
    }
}
