package com.enlacesos.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat

/** Ubicación por GPS del teléfono. El GPS funciona sin internet (mejor al aire libre). */
@SuppressLint("MissingPermission")
object Loc {
    @Volatile var last: Location? = null
        private set
    private var lm: LocationManager? = null
    private var active = false
    private var stopWhenIdle = false
    private val waiters = mutableListOf<(Location) -> Unit>()

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = accept(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    fun hasPermission(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun gpsEnabled(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isProviderEnabled(LocationManager.GPS_PROVIDER)
    }.getOrDefault(false)

    /** Segundos desde la última posición (o un número grande si no hay). */
    fun ageSec(): Long = last?.let { (System.currentTimeMillis() - it.time) / 1000 } ?: Long.MAX_VALUE

    fun start(ctx: Context) {
        stopWhenIdle = false
        if (active || !hasPermission(ctx)) return
        val m = ctx.applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm = m
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            runCatching { m.getLastKnownLocation(p)?.let { accept(it, notify = false) } }
        }
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            runCatching {
                if (m.isProviderEnabled(p)) m.requestLocationUpdates(p, 3000L, 0f, listener, Looper.getMainLooper())
            }
        }
        active = true
    }

    /** Deja de usar el GPS (salvo que haya alguien esperando una posición). */
    fun stop() {
        if (!active) return
        if (synchronized(waiters) { waiters.isNotEmpty() }) {
            stopWhenIdle = true
            return
        }
        runCatching { lm?.removeUpdates(listener) }
        active = false
    }

    /** Llama a cb (en el hilo principal) apenas haya una posición razonable. */
    fun awaitFix(ctx: Context, cb: (Location) -> Unit) {
        synchronized(waiters) { waiters += cb }
        val wasActive = active
        val pendingStop = stopWhenIdle
        start(ctx)
        // Si el GPS estaba apagado (app en segundo plano), apagarlo otra vez tras la posición
        if (!wasActive || pendingStop) stopWhenIdle = true
    }

    private fun accept(l: Location, notify: Boolean = true) {
        val cur = last
        if (cur == null || l.time > cur.time + 60_000 || (l.time >= cur.time && l.accuracy <= cur.accuracy * 1.5f)) {
            last = l
        }
        if (notify && l.accuracy <= 150f) {
            val w = synchronized(waiters) { waiters.toList().also { waiters.clear() } }
            w.forEach { it(l) }
            if (stopWhenIdle && w.isNotEmpty()) stop()
        }
    }
}
