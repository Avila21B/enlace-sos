package com.enlacesos.app

import android.location.Location
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Textos para mostrar mensajes. */
object Fmt {
    private val hour = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dayHour = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    fun time(ts: Long): String {
        val oneDay = 24 * 3600 * 1000L
        return if (System.currentTimeMillis() - ts < oneDay) hour.format(Date(ts)) else dayHour.format(Date(ts))
    }

    fun body(m: Msg): String = buildString {
        when (m.type) {
            MsgType.SOS -> append("🆘 ¡EMERGENCIA! ").append(m.text.ifEmpty { "Necesito ayuda" })
            MsgType.LOCATION -> append("📍 ").append(m.text.ifEmpty { "Mi ubicación" })
            else -> append(m.text)
        }
        if (m.hasLocation) append("\n").append(locLine(m))
    }

    fun locLine(m: Msg): String {
        val lat = m.lat ?: return ""
        val lon = m.lon ?: return ""
        val s = StringBuilder(String.format(Locale.US, "%.5f, %.5f", lat, lon))
        m.acc?.let { s.append(" (±${it.roundToInt()} m)") }
        val me = Loc.last
        if (me != null && m.fromId != Hub.myId) {
            val r = FloatArray(2)
            Location.distanceBetween(me.latitude, me.longitude, lat, lon, r)
            s.append("\n➡️ Está a ${distance(r[0])} hacia el ${compass(r[1])} de ti")
        }
        return s.toString()
    }

    fun meta(m: Msg): String = buildString {
        append(time(m.ts))
        if (m.hops > 0) append(" · vía ${m.hops} ${if (m.hops == 1) "relevo" else "relevos"}")
        m.battery?.let { append(" · 🔋$it%") }
        if (m.hasLocation) append(" · toca para abrir el mapa")
    }

    fun distance(meters: Float): String =
        if (meters < 1000) "${meters.roundToInt()} m" else String.format(Locale.US, "%.1f km", meters / 1000)

    fun compass(bearing: Float): String {
        val names = arrayOf("norte", "noreste", "este", "sureste", "sur", "suroeste", "oeste", "noroeste")
        val b = ((bearing % 360) + 360) % 360
        return names[((b + 22.5f) / 45f).toInt() % 8]
    }
}
