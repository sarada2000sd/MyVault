package com.sarada.myvault.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class VaultEntry(
    val id: String = UUID.randomUUID().toString(),
    val category: String,
    val title: String,
    val fields: Map<String, String>,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("category", category)
        put("title", title)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("fields", JSONObject().apply {
            fields.forEach { (key, value) -> put(key, value) }
        })
    }

    companion object {
        fun fromJson(json: JSONObject): VaultEntry {
            val fieldsJson = json.optJSONObject("fields") ?: JSONObject()
            val fields = buildMap {
                val keys = fieldsJson.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val value = fieldsJson.optString(key, "")
                    if (value.isNotBlank()) put(key, value)
                }
            }
            return VaultEntry(
                id = json.optString("id", UUID.randomUUID().toString()),
                category = json.optString("category", "Secure Note"),
                title = json.optString("title", "Untitled"),
                fields = fields,
                createdAt = json.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = json.optLong("updatedAt", System.currentTimeMillis())
            )
        }
    }
}

object VaultJson {
    fun encode(entries: List<VaultEntry>): ByteArray {
        val array = JSONArray()
        entries.forEach { array.put(it.toJson()) }
        return JSONObject()
            .put("schemaVersion", 1)
            .put("entries", array)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): List<VaultEntry> {
        require(bytes.size <= 20 * 1024 * 1024) { "Vault file is too large." }
        val root = JSONObject(bytes.toString(Charsets.UTF_8))
        require(root.optInt("schemaVersion") == 1) { "Unsupported vault format." }
        val array = root.optJSONArray("entries") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                add(VaultEntry.fromJson(item))
            }
        }
    }
}
