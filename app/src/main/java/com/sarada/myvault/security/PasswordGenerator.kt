package com.sarada.myvault.security

import java.security.SecureRandom

data class PasswordOptions(
    val uppercaseCount: Int,
    val lowercaseCount: Int,
    val numberCount: Int,
    val symbolCount: Int,
    val symbols: String = "@#$%&*!?_+-=",
    val excludeAmbiguous: Boolean = true
) {
    val length: Int
        get() = uppercaseCount + lowercaseCount + numberCount + symbolCount
}

object PasswordGenerator {
    private val random = SecureRandom()
    private const val UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijkmnopqrstuvwxyz"
    private const val DIGITS = "23456789"
    private const val AMBIGUOUS = "0O1lI"

    fun generate(options: PasswordOptions): String {
        require(options.uppercaseCount >= 0 && options.lowercaseCount >= 0 &&
            options.numberCount >= 0 && options.symbolCount >= 0) {
            "Character counts cannot be negative."
        }
        require(options.length in 4..64) { "Password length must be between 4 and 64 characters." }
        require(options.symbolCount == 0 || options.symbols.isNotEmpty()) {
            "Select at least one symbol or set the symbol count to zero."
        }

        val upper = if (options.excludeAmbiguous) UPPER.filterNot { it in AMBIGUOUS } else UPPER
        val lower = if (options.excludeAmbiguous) LOWER.filterNot { it in AMBIGUOUS } else LOWER
        val digits = if (options.excludeAmbiguous) DIGITS.filterNot { it in AMBIGUOUS } else DIGITS

        val chars = ArrayList<Char>(options.length)
        repeat(options.uppercaseCount) { chars += upper[random.nextInt(upper.length)] }
        repeat(options.lowercaseCount) { chars += lower[random.nextInt(lower.length)] }
        repeat(options.numberCount) { chars += digits[random.nextInt(digits.length)] }
        val symbolPool = options.symbols.toSet().toList()
        repeat(options.symbolCount) { chars.add(symbolPool[random.nextInt(symbolPool.size)]) }

        // Fisher–Yates over the whole password: no character type is fixed at the start.
        for (index in chars.lastIndex downTo 1) {
            val swapIndex = random.nextInt(index + 1)
            val temporary = chars[index]
            chars[index] = chars[swapIndex]
            chars[swapIndex] = temporary
        }
        return chars.joinToString("")
    }
}
