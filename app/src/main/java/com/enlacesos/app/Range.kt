package com.enlacesos.app

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Convierte la intensidad de señal (RSSI, en dBm) en una distancia aproximada.
 * Modelo de pérdida por distancia: d = 10 ^ ((P1m - RSSI) / (10 * n)).
 * Es una estimación: paredes, cuerpos y bolsillos la alteran.
 */
object Range {
    private const val DEFAULT_TX = -59
    private const val N = 2.5

    fun txPower(): Int = Hub.prefs().getInt("txPower", DEFAULT_TX)
    fun calibrate(rssiAtOneMeter: Int) = Hub.prefs().edit().putInt("txPower", rssiAtOneMeter).apply()
    fun resetCalibration() = Hub.prefs().edit().remove("txPower").apply()

    fun meters(rssi: Double): Double =
        10.0.pow((txPower() - rssi) / (10 * N)).coerceIn(0.1, 300.0)

    fun distanceText(rssi: Double): String {
        val m = meters(rssi)
        return when {
            m < 1 -> "< 1 m"
            m < 10 -> "~" + String.format("%.1f m", m)
            else -> "~${m.roundToInt()} m"
        }
    }

    /** -100 dBm = 0 %, -50 dBm = 100 % */
    fun percent(rssi: Double): Int = ((rssi + 100) / 50.0 * 100).roundToInt().coerceIn(0, 100)

    fun quality(rssi: Double): String = when {
        rssi >= -60 -> "Señal excelente"
        rssi >= -70 -> "Señal buena"
        rssi >= -80 -> "Señal regular"
        rssi >= -88 -> "Señal débil: no te alejes más"
        else -> "Al límite: acércate"
    }

    fun color(rssi: Double): Int = when {
        rssi >= -70 -> 0xFF43A047.toInt()
        rssi >= -80 -> 0xFFFFB300.toInt()
        else -> 0xFFE53935.toInt()
    }
}
