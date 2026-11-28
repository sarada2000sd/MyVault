package com.sarada.myvault.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VaultEntryTest {
    @Test
    fun entryJsonRoundTripKeepsOnlyProvidedFields() {
        val entry = VaultEntry(
            id = "entry-1",
            category = "Bank Account",
            title = "Example bank",
            fields = mapOf("username" to "sample-user", "password" to "not-a-real-password")
        )
        val decoded = VaultJson.decode(VaultJson.encode(listOf(entry)))
        assertEquals(1, decoded.size)
        assertEquals(entry.id, decoded.first().id)
        assertEquals(entry.fields, decoded.first().fields)
    }
}
