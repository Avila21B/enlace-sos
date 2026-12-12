package com.enlacesos.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.SharedPreferences
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Centro de la red Bluetooth:
 * - Escucha conexiones entrantes (RFCOMM, Bluetooth clásico).
 * - Se conecta a otros teléfonos y se reconecta sola con la familia.
 * - Reenvía cada mensaje a los demás conectados (relevo), así el mensaje
 *   puede saltar de un teléfono a otro y llegar más lejos.
 * - Cuando alguien se conecta, le pasa los mensajes de las últimas 2 horas
 *   que no tenía (así nadie se pierde un SOS enviado mientras estaba lejos).
 */
@SuppressLint("MissingPermission")
object Hub {
    private const val TAG = "EnlaceHub"
    private const val SDP_NAME = "EnlaceSOS"
    private val UUID_SECURE: UUID = UUID.fromString("7a1c3e52-4b8d-4f6e-9a21-5c0d8e3f1b47")
    private val UUID_INSECURE: UUID = UUID.fromString("b3e9f0a4-2d6c-4e18-8f73-1a5b9c4d7e20")
    private const val SYNC_WINDOW_MS = 2 * 60 * 60 * 1000L
    private const val PING_EVERY_MS = 5_000L
    private const val DEAD_AFTER_MS = 45_000L

    interface Listener {
        fun onMessage(m: Msg) {}
        fun onPeersChanged() {}
        fun onRadar() {}
        fun onInfo(text: String) {}
    }

    lateinit var appContext: Context
        private set
    var myId = ""
        private set
    var myName = ""
        private set

    /** true mientras la pestaña Alcance hace una búsqueda clásica (no interrumpirla). */
    @Volatile var discovering = false

    val connections = CopyOnWriteArrayList<Conn>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val history = ArrayList<Msg>()
    private val seen = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 5000
    }
    private val main = Handler(Looper.getMainLooper())
    private val serverSockets = CopyOnWriteArrayList<BluetoothServerSocket>()
    private val connecting = Collections.synchronizedSet(HashSet<String>())
    private val lastAutoConnect = ConcurrentHashMap<String, Long>()
    private val weakSignal = Collections.synchronizedSet(HashSet<String>())
    @Volatile private var generation = 0
    @Volatile private var running = false
    private var lastRadarPush = 0L

    val adapter: BluetoothAdapter?
        get() = (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    val isInitialized: Boolean get() = ::appContext.isInitialized

    fun init(ctx: Context) {
        if (isInitialized) return
        appContext = ctx.applicationContext
        val p = prefs()
        myId = p.getString("myId", null) ?: UUID.randomUUID().toString().replace("-", "").take(8).also {
            p.edit().putString("myId", it).apply()
        }
        myName = p.getString("myName", "") ?: ""
        val saved = Store.load(appContext)
        synchronized(history) { history.addAll(saved) }
        synchronized(seen) { saved.forEach { seen[it.id] = true } }
    }

    fun prefs(): SharedPreferences = appContext.getSharedPreferences("enlace", Context.MODE_PRIVATE)

    fun setName(name: String) {
        myName = name.trim()
        prefs().edit().putString("myName", myName).apply()
        connections.forEach { it.send(hello()) }
    }

    fun addListener(l: Listener) = listeners.addIfAbsent(l)
    fun removeListener(l: Listener) = listeners.remove(l)

    fun messages(): List<Msg> = synchronized(history) { history.toList() }

    fun clearHistory() {
        synchronized(history) { history.clear() }
        Store.clear(appContext)
    }

    fun connectedPeers(): List<Conn> = connections.filter { it.peerId != null }
    fun isConnected(address: String) = connections.any { it.device.address == address }
    fun isConnecting(address: String) = connecting.contains(address)

    fun nameFor(peerId: String): String =
        connections.firstOrNull { it.peerId == peerId }?.peerName
            ?: Family.byId(peerId)?.name
            ?: "Teléfono con Enlace SOS"

    // ------------------------------------------------------------------ ciclo de vida

    fun start() {
        if (running) return
        running = true
        val gen = ++generation
        thread(name = "accept-secure") { acceptLoop(true, gen) }
        thread(name = "accept-insecure") { acceptLoop(false, gen) }
        thread(name = "keepalive") { keepAliveLoop(gen) }
        thread(name = "reconnect") { reconnectLoop(gen) }
    }

    fun stop() {
        running = false
        generation++
        serverSockets.forEach { runCatching { it.close() } }
        serverSockets.clear()
        dropAll()
    }

    fun dropAll() = connections.forEach { it.close() }

    private fun alive(gen: Int) = running && gen == generation

    private fun acceptLoop(secure: Boolean, gen: Int) {
        while (alive(gen)) {
            var ss: BluetoothServerSocket? = null
            try {
                val a = adapter
                if (a == null || !a.isEnabled) {
                    Thread.sleep(3000)
                    continue
                }
                ss = if (secure) {
                    a.listenUsingRfcommWithServiceRecord(SDP_NAME, UUID_SECURE)
                } else {
                    a.listenUsingInsecureRfcommWithServiceRecord("$SDP_NAME-i", UUID_INSECURE)
                }
                serverSockets.add(ss)
                while (alive(gen)) {
                    val s = ss.accept() ?: break
                    onSocket(s, outgoing = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "accept($secure): ${e.message}")
                sleepQuiet(2000)
            } finally {
                ss?.let {
                    serverSockets.remove(it)
                    runCatching { it.close() }
                }
            }
        }
    }

    // ------------------------------------------------------------------ conectar

    /** Conecta en segundo plano. quiet = reconexión automática (sin avisos ni emparejamiento). */
    fun connect(device: BluetoothDevice, quiet: Boolean = false) {
        thread(name = "connect") { connectBlocking(device, quiet) }
    }

    private fun connectBlocking(device: BluetoothDevice, quiet: Boolean) {
        val addr = device.address
        if (isConnected(addr) || !connecting.add(addr)) return
        main.post { listeners.forEach { it.onPeersChanged() } }
        try {
            runCatching { adapter?.cancelDiscovery() }
            if (!quiet) info("Conectando con ${label(device)}…")
            val sock = open(device, allowPairing = !quiet)
            if (sock != null) {
                onSocket(sock, outgoing = true)
            } else if (!quiet) {
                info("No se pudo conectar con ${label(device)}. Debe tener Enlace SOS abierto y el Bluetooth encendido.")
            }
        } finally {
            connecting.remove(addr)
            main.post { listeners.forEach { it.onPeersChanged() } }
        }
    }

    private fun open(d: BluetoothDevice, allowPairing: Boolean): BluetoothSocket? {
        // 1) Sin emparejar (no pide código).  2) Seguro (puede pedir emparejar la primera vez).
        for (secure in listOf(false, true)) {
            if (secure && !allowPairing && d.bondState != BluetoothDevice.BOND_BONDED) continue
            val s = try {
                if (secure) d.createRfcommSocketToServiceRecord(UUID_SECURE)
                else d.createInsecureRfcommSocketToServiceRecord(UUID_INSECURE)
            } catch (e: Exception) {
                null
            } ?: continue
            try {
                s.connect()
                return s
            } catch (e: IOException) {
                Log.w(TAG, "connect($secure) ${d.address}: ${e.message}")
                runCatching { s.close() }
            }
        }
        return null
    }

    fun disconnect(address: String) {
        connections.filter { it.device.address == address }.forEach {
            it.silent = true
            it.close()
        }
    }

    private fun onSocket(s: BluetoothSocket, outgoing: Boolean) {
        val c = Conn(s, outgoing)
        connections.add(c)
        c.startReading()
        c.send(hello())
        notifyPeers()
    }

    internal fun onClosed(c: Conn) {
        if (!connections.remove(c)) return
        notifyPeers()
        val name = c.peerName ?: return
        if (c.silent) return
        // Si sigue conectado por otro canal (conexión duplicada) no avisar
        if (connections.any { it.peerId == c.peerId }) return
        info("Se perdió la conexión con $name")
        if (!MainActivity.visible) {
            Alerts.notify(appContext, Alerts.CH_MSG, 7000 + name.hashCode() % 1000,
                "Se perdió la conexión con $name",
                "Probablemente se alejó demasiado. La app intentará reconectar sola cuando vuelva a estar cerca.")
        }
    }

    private fun hello() = Msg(type = MsgType.HELLO, fromId = myId, fromName = myName, ttl = 0)

    // ------------------------------------------------------------------ mensajes

    fun newMsg(type: MsgType, text: String = "", withLocation: Boolean = false): Msg {
        val l = if (withLocation) Loc.last else null
        return Msg(
            type = type, fromId = myId, fromName = myName, text = text,
            lat = l?.latitude, lon = l?.longitude, acc = l?.accuracy,
            battery = if (withLocation || type == MsgType.SOS) battery() else null,
        )
    }

    /** Envía un mensaje propio a todos los conectados (y queda guardado para reenviarlo luego). */
    fun send(m: Msg) {
        markSeen(m.id)
        record(m)
        connections.forEach { it.send(m) }
    }

    internal fun handleIncoming(c: Conn, m: Msg) {
        c.lastSeen = System.currentTimeMillis()
        when (m.type) {
            MsgType.HELLO -> {
                onHello(c, m)
                return
            }
            MsgType.PING -> {
                c.send(Msg(type = MsgType.PONG, fromId = myId, fromName = myName, text = m.text, ttl = 0))
                return
            }
            MsgType.PONG -> {
                m.text.toLongOrNull()?.let { c.rttMs = System.currentTimeMillis() - it }
                notifyPeers()
                return
            }
            else -> Unit
        }
        if (!markSeen(m.id)) return          // ya lo teníamos
        if (m.fromId == myId) return          // es nuestro, vuelto por otro camino
        record(m)
        Alerts.onIncoming(appContext, m)
        if (m.ttl > 0) {
            val fwd = m.copy(ttl = m.ttl - 1, hops = m.hops + 1)
            connections.forEach { if (it !== c) it.send(fwd) }
        }
    }

    private fun onHello(c: Conn, m: Msg) {
        val firstHello = c.peerId == null
        c.peerId = m.fromId
        c.peerName = m.fromName.ifBlank { label(c.device) }

        // Dos conexiones con la misma persona (ambos se conectaron a la vez):
        // los dos teléfonos se quedan con la que inició el de id menor.
        val dup = connections.firstOrNull { it !== c && it.peerId == m.fromId }
        if (dup != null) {
            val keeper = minOf(myId, m.fromId)
            fun initiator(x: Conn) = if (x.outgoing) myId else m.fromId
            if (initiator(c) != keeper && initiator(dup) == keeper) {
                c.silent = true
                c.close()
                return
            }
            dup.silent = true
            dup.close()
        }

        Family.save(c.device.address, c.peerName ?: "", m.fromId)
        if (firstHello) {
            info("Conectado con ${c.peerName}")
            // Ponerlo al día con lo que se perdió
            val cutoff = System.currentTimeMillis() - SYNC_WINDOW_MS
            val recent = synchronized(history) { history.filter { it.ts > cutoff && it.isChat }.takeLast(60) }
            recent.forEach { c.send(it.copy(ttl = 2)) }
        }
        notifyPeers()
    }

    private fun markSeen(id: String): Boolean = synchronized(seen) {
        if (seen.containsKey(id)) false else {
            seen[id] = true
            true
        }
    }

    private fun record(m: Msg) {
        synchronized(history) {
            history.add(m)
            if (history.size > 1000) history.removeAt(0)
        }
        Store.append(appContext, m)
        main.post { listeners.forEach { it.onMessage(m) } }
    }

    // ------------------------------------------------------------------ radar (BLE)

    /** Llamado por Radar cada vez que detecta a otro teléfono con la app. */
    fun onRadar(peerId: String, rssi: Double) {
        val now = System.currentTimeMillis()

        // Reconexión inmediata si es familia y está al alcance
        val fm = Family.byId(peerId)
        if (fm != null && !isConnected(fm.address) && !isConnecting(fm.address) && !discovering) {
            val last = lastAutoConnect[peerId]
            val wait = if (myId < peerId) 15_000L else 40_000L   // evita que ambos llamen a la vez
            if (last == null && myId > peerId) {
                lastAutoConnect[peerId] = now
            } else if (last == null || now - last > wait) {
                lastAutoConnect[peerId] = now
                adapter?.let { a -> runCatching { connect(a.getRemoteDevice(fm.address), quiet = true) } }
            }
        }

        // Aviso de alejamiento
        val conn = connections.firstOrNull { it.peerId == peerId }
        if (conn != null) {
            if (rssi < -88 && weakSignal.add(peerId)) {
                Alerts.buzz(appContext, 400)
                Alerts.notify(appContext, Alerts.CH_MSG, 8000 + peerId.hashCode() % 1000,
                    "⚠️ Te estás alejando de ${conn.peerName}",
                    "Señal débil (${Range.distanceText(rssi)}). Si se alejan más se cortará la comunicación.")
                info("⚠️ Señal débil con ${conn.peerName}: no se alejen más")
            } else if (rssi > -80) {
                weakSignal.remove(peerId)
            }
        }

        if (now - lastRadarPush > 700) {
            lastRadarPush = now
            main.post { listeners.forEach { it.onRadar() } }
        }
    }

    // ------------------------------------------------------------------ hilos de mantenimiento

    private fun keepAliveLoop(gen: Int) {
        while (alive(gen)) {
            sleepQuiet(PING_EVERY_MS)
            val now = System.currentTimeMillis()
            connections.forEach { c ->
                if (now - c.lastSeen > DEAD_AFTER_MS) c.close()
                else c.send(Msg(type = MsgType.PING, fromId = myId, fromName = myName, text = now.toString(), ttl = 0))
            }
        }
    }

    /** Respaldo por si el radar BLE no funciona en algún teléfono: reintenta con la familia cada ~30 s. */
    private fun reconnectLoop(gen: Int) {
        sleepQuiet(4000)
        while (alive(gen)) {
            val a = adapter
            if (a != null && a.isEnabled && !discovering) {
                for (f in Family.all()) {
                    if (!alive(gen) || discovering) break
                    if (isConnected(f.address) || isConnecting(f.address)) continue
                    runCatching { connectBlocking(a.getRemoteDevice(f.address), quiet = true) }
                }
            }
            sleepQuiet(25_000L + Random.nextLong(10_000L))
        }
    }

    // ------------------------------------------------------------------ utilidades

    private fun notifyPeers() = main.post { listeners.forEach { it.onPeersChanged() } }

    private fun info(text: String) = main.post { listeners.forEach { it.onInfo(text) } }

    fun label(d: BluetoothDevice): String =
        Family.byAddress(d.address)?.name?.takeIf { it.isNotBlank() }
            ?: runCatching { d.name }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: d.address

    fun battery(): Int? = runCatching {
        val bm = appContext.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
    }.getOrNull()

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }
}

/** Una conexión Bluetooth abierta con otro teléfono. */
@SuppressLint("MissingPermission")
class Conn(private val socket: BluetoothSocket, val outgoing: Boolean) {
    val device: BluetoothDevice = socket.remoteDevice
    @Volatile var peerId: String? = null
    @Volatile var peerName: String? = null
    @Volatile var lastSeen = System.currentTimeMillis()
    @Volatile var rttMs: Long = -1
    @Volatile var silent = false
    @Volatile private var closed = false
    private val writer = BufferedWriter(OutputStreamWriter(socket.outputStream, Charsets.UTF_8))
    private val out = Executors.newSingleThreadExecutor()

    val label: String get() = peerName ?: Hub.label(device)

    fun startReading() {
        thread(name = "read-${device.address}") {
            try {
                val r = BufferedReader(InputStreamReader(socket.inputStream, Charsets.UTF_8))
                while (!closed) {
                    val line = r.readLine() ?: break
                    Msg.fromJson(line)?.let { Hub.handleIncoming(this, it) }
                }
            } catch (_: IOException) {
            } finally {
                close()
            }
        }
    }

    fun send(m: Msg) {
        if (closed) return
        try {
            out.execute {
                try {
                    writer.write(m.toJson())
                    writer.write("\n")
                    writer.flush()
                } catch (e: IOException) {
                    close()
                }
            }
        } catch (_: RejectedExecutionException) {
        }
    }

    fun close() {
        if (closed) return
        closed = true
        out.shutdown()
        runCatching { socket.close() }
        Hub.onClosed(this)
    }
}
