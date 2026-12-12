package com.enlacesos.app

import org.json.JSONObject
import java.util.UUID

enum class MsgType { HELLO, PING, PONG, TEXT, STATUS, SOS, LOCATION }

/**
 * Un mensaje viaja como una línea JSON por el socket Bluetooth.
 * ttl = cuántos saltos más puede dar (relevo de teléfono en teléfono).
 */
data class Msg(
    val type: MsgType,
    val fromId: String,
    val fromName: String,
    val text: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val acc: Float? = null,
    val battery: Int? = null,
    val id: String = UUID.randomUUID().toString().replace("-", "").take(16),
    val ts: Long = System.currentTimeMillis(),
    val ttl: Int = DEFAULT_TTL,
    val hops: Int = 0,
) {
    val hasLocation: Boolean get() = lat != null && lon != null
    val isChat: Boolean
        get() = type == MsgType.TEXT || type == MsgType.STATUS || type == MsgType.SOS || type == MsgType.LOCATION

    fun toJson(): String {
        val o = JSONObject()
        o.put("i", id)
        o.put("y", type.name)
        o.put("f", fromId)
        o.put("n", fromName)
        if (text.isNotEmpty()) o.put("t", text)
        lat?.let { o.put("la", it) }
        lon?.let { o.put("lo", it) }
        acc?.let { o.put("a", it.toDouble()) }
        battery?.let { o.put("b", it) }
        o.put("s", ts)
        o.put("l", ttl)
        o.put("h", hops)
        return o.toString()
    }

    companion object {
        const val DEFAULT_TTL = 5

        fun fromJson(s: String): Msg? = try {
            val o = JSONObject(s)
            Msg(
                type = MsgType.valueOf(o.getString("y")),
                fromId = o.getString("f"),
                fromName = o.optString("n", "?"),
                text = o.optString("t", ""),
                lat = if (o.has("la")) o.getDouble("la") else null,
                lon = if (o.has("lo")) o.getDouble("lo") else null,
                acc = if (o.has("a")) o.getDouble("a").toFloat() else null,
                battery = if (o.has("b")) o.getInt("b") else null,
                id = o.getString("i"),
                ts = o.optLong("s", System.currentTimeMillis()),
                ttl = o.optInt("l", 0),
                hops = o.optInt("h", 0),
            )
        } catch (e: Exception) {
            null
        }
    }
}
