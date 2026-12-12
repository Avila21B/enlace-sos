package com.enlacesos.app

import org.json.JSONArray
import org.json.JSONObject

data class FamilyMember(val address: String, val name: String, val id: String)

/**
 * Teléfonos con los que ya te conectaste alguna vez.
 * La app intenta reconectarse sola con ellos cuando están cerca.
 */
object Family {
    private const val KEY = "family"
    private var cache: List<FamilyMember>? = null

    @Synchronized
    fun all(): List<FamilyMember> {
        cache?.let { return it }
        val raw = Hub.prefs().getString(KEY, "[]") ?: "[]"
        val list = try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                FamilyMember(o.getString("a"), o.optString("n"), o.optString("i"))
            }
        } catch (e: Exception) {
            emptyList()
        }
        cache = list
        return list
    }

    @Synchronized
    fun save(address: String, name: String, id: String) {
        val current = all().firstOrNull { it.address == address }
        if (current != null && current.name == name && current.id == id) return
        write(all().filter { it.address != address && it.id != id } + FamilyMember(address, name, id))
    }

    @Synchronized
    fun remove(address: String) = write(all().filter { it.address != address })

    fun byAddress(address: String) = all().firstOrNull { it.address == address }
    fun byId(id: String) = all().firstOrNull { it.id == id }

    private fun write(list: List<FamilyMember>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("a", it.address).put("n", it.name).put("i", it.id)) }
        Hub.prefs().edit().putString(KEY, arr.toString()).apply()
        cache = list
    }
}
