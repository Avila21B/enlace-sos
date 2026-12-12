package com.enlacesos.app

import android.annotation.SuppressLint
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid
import java.util.concurrent.ConcurrentHashMap

/**
 * Radar familiar por Bluetooth de baja energía (BLE).
 * Cada teléfono emite una pequeña señal con su identificador y escucha la de los demás.
 * Con la intensidad recibida se estima a qué distancia está cada familiar,
 * sin que nadie tenga que ponerse "visible".
 */
@SuppressLint("MissingPermission")
object Radar {
    private val SERVICE: ParcelUuid = ParcelUuid.fromString("0000FCB7-0000-1000-8000-00805F9B34FB")
    private val MAGIC = byteArrayOf(0x45, 0x53) // "ES"

    class Entry(val id: String) {
        @Volatile var rssi = -100.0
        @Volatile var raw = -100
        @Volatile var lastSeen = 0L
    }

    val entries = ConcurrentHashMap<String, Entry>()

    @Volatile var status = "Radar apagado"
        private set
    private var advCb: AdvertiseCallback? = null
    private var scanCb: ScanCallback? = null

    fun fresh(maxAgeMs: Long = 20_000): List<Entry> {
        val now = System.currentTimeMillis()
        return entries.values.filter { now - it.lastSeen < maxAgeMs }
    }

    fun entryFor(id: String): Entry? = entries[id]?.takeIf { System.currentTimeMillis() - it.lastSeen < 20_000 }

    @Synchronized
    fun start() {
        val a = Hub.adapter ?: return
        if (!a.isEnabled) {
            status = "Bluetooth apagado"
            return
        }
        try {
            startScan()
            startAdvertising()
        } catch (e: SecurityException) {
            status = "Faltan permisos de Bluetooth"
        } catch (e: Exception) {
            status = "Radar no disponible: ${e.message}"
        }
    }

    @Synchronized
    fun stop() {
        val a = Hub.adapter
        try {
            advCb?.let { a?.bluetoothLeAdvertiser?.stopAdvertising(it) }
        } catch (_: Exception) {
        }
        try {
            scanCb?.let { a?.bluetoothLeScanner?.stopScan(it) }
        } catch (_: Exception) {
        }
        advCb = null
        scanCb = null
        status = "Radar apagado"
    }

    fun restart() {
        stop()
        start()
    }

    private fun startAdvertising() {
        if (advCb != null) return
        val adv = Hub.adapter?.bluetoothLeAdvertiser
        if (adv == null) {
            status = "Radar activo (este teléfono detecta, pero no puede emitir su señal)"
            return
        }
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(false)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceData(SERVICE, MAGIC + Hub.myId.toByteArray(Charsets.US_ASCII))
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                advCb = null
                status = "Radar activo (no se pudo emitir la señal propia, código $errorCode)"
            }
        }
        advCb = cb
        adv.startAdvertising(settings, data, cb)
    }

    private fun startScan() {
        if (scanCb != null) return
        val scanner = Hub.adapter?.bluetoothLeScanner ?: run {
            status = "Este teléfono no tiene Bluetooth de baja energía"
            return
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach { handle(it) }
            override fun onScanFailed(errorCode: Int) {
                scanCb = null
                status = "El radar falló (código $errorCode). Apaga y enciende el Bluetooth."
            }
        }
        scanCb = cb
        val filter = ScanFilter.Builder().setServiceData(SERVICE, MAGIC, byteArrayOf(-1, -1)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        scanner.startScan(listOf(filter), settings, cb)
        status = "Radar activo"
    }

    private fun handle(r: ScanResult) {
        val d = r.scanRecord?.getServiceData(SERVICE) ?: return
        if (d.size < 3 || d[0] != MAGIC[0] || d[1] != MAGIC[1]) return
        val id = String(d, 2, d.size - 2, Charsets.US_ASCII)
        if (id == Hub.myId) return
        val now = System.currentTimeMillis()
        val e = entries.getOrPut(id) { Entry(id) }
        // Promedio suave para que la distancia no salte tanto
        e.rssi = if (now - e.lastSeen > 15_000) r.rssi.toDouble() else e.rssi * 0.7 + r.rssi * 0.3
        e.raw = r.rssi
        e.lastSeen = now
        Hub.onRadar(id, e.rssi)
    }
}
