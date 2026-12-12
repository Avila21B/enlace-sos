package com.enlacesos.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

/**
 * Pestaña "Alcance":
 * - Radar familiar (BLE): distancia aproximada a cada familiar con la app, en vivo.
 * - Búsqueda Bluetooth clásica: encontrar teléfonos para conectarse la primera vez.
 */
@SuppressLint("MissingPermission")
class NearbyTab(private val act: MainActivity, root: View) : Hub.Listener {

    private sealed class Row {
        data class Header(val title: String, val sub: String) : Row()
        data class Item(
            val title: String,
            val detail: String,
            val rssi: Double?,
            val raw: Int?,
            val device: BluetoothDevice?,
            val connected: Boolean,
        ) : Row()
    }

    private class Found(val device: BluetoothDevice) {
        var rssi = -100.0
        var raw = -100
        var lastSeen = 0L
    }

    private val summary: TextView = root.findViewById(R.id.rangeSummary)
    private val list: RecyclerView = root.findViewById(R.id.nearbyList)
    private val btnScan: MaterialButton = root.findViewById(R.id.btnScan)
    private val swContinuous: MaterialSwitch = root.findViewById(R.id.swContinuous)
    private val adapter = RowAdapter()
    private val found = LinkedHashMap<String, Found>()
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false
    private var shown = false
    private val ticker = object : Runnable {
        override fun run() {
            rebuild()
            handler.postDelayed(this, 3000)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = IntentCompat.getParcelableExtra(i, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
                    val rssi = i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt()
                    val f = found.getOrPut(d.address) { Found(d) }
                    if (rssi != Short.MIN_VALUE.toInt()) {
                        f.rssi = if (System.currentTimeMillis() - f.lastSeen > 30_000) rssi.toDouble() else f.rssi * 0.6 + rssi * 0.4
                        f.raw = rssi
                    }
                    f.lastSeen = System.currentTimeMillis()
                    rebuild()
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> {
                    Hub.discovering = true
                    btnScan.text = "Buscando…"
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> {
                    if (swContinuous.isChecked && shown) {
                        runCatching { Hub.adapter?.startDiscovery() }
                    } else {
                        Hub.discovering = false
                        btnScan.text = "Buscar"
                        rebuild()
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> rebuild()
            }
        }
    }

    init {
        list.layoutManager = LinearLayoutManager(act)
        list.adapter = adapter
        btnScan.setOnClickListener { scan() }
        root.findViewById<MaterialButton>(R.id.btnVisible).setOnClickListener { act.makeVisible() }
        swContinuous.setOnCheckedChangeListener { _, on -> if (on) scan() }
        rebuild()
    }

    fun register() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }
        ContextCompat.registerReceiver(act, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        registered = true
        handler.post(ticker)
    }

    fun unregister() {
        if (!registered) return
        runCatching { act.unregisterReceiver(receiver) }
        registered = false
        handler.removeCallbacks(ticker)
        if (Hub.discovering) runCatching { Hub.adapter?.cancelDiscovery() }
        Hub.discovering = false
        btnScan.text = "Buscar"
    }

    fun onShown(isShown: Boolean) {
        shown = isShown
        if (isShown) rebuild()
    }

    private fun scan() {
        if (!act.ensureReady()) return
        val a = Hub.adapter ?: return
        try {
            if (a.isDiscovering) a.cancelDiscovery()
            Hub.discovering = true
            if (!a.startDiscovery()) {
                Hub.discovering = false
                act.toast("No se pudo iniciar la búsqueda. ¿Está activada la ubicación del teléfono?")
            }
        } catch (e: SecurityException) {
            Hub.discovering = false
            act.requestPerms()
        }
    }

    override fun onRadar() = rebuild()
    override fun onPeersChanged() = rebuild()

    private fun rebuild() {
        if (!Hub.isInitialized) return
        val rows = ArrayList<Row>()
        val a = Hub.adapter
        val btOn = a?.isEnabled == true
        val connected = Hub.connectedPeers()

        // Resumen de alcance
        summary.text = when {
            a == null -> "Este teléfono no tiene Bluetooth"
            !btOn -> "⚠️ Bluetooth apagado: actívalo para comunicarte"
            connected.isEmpty() -> "Sin conexión. Busca a tu familia abajo."
            else -> {
                val far = connected.mapNotNull { c -> c.peerId?.let { Radar.entryFor(it) }?.let { c to it } }
                    .minByOrNull { it.second.rssi }
                if (far == null) "🟢 Conectado con ${connected.size}. Distancia: esperando radar…"
                else "🟢 Conectado con ${connected.size}. El más lejano: ${far.first.label} " +
                    "${Range.distanceText(far.second.rssi)} · ${Range.quality(far.second.rssi)}"
            }
        }

        // Radar familiar (BLE)
        rows += Row.Header("📡 Radar familiar", Radar.status + " · se actualiza solo, sin hacer nada")
        val radar = Radar.fresh().sortedByDescending { it.rssi }
        if (radar.isEmpty()) {
            rows += Row.Item("Nadie con Enlace SOS al alcance",
                "Cuando un familiar con la app abierta esté cerca aparecerá aquí con su distancia.",
                null, null, null, false)
        }
        radar.forEach { e ->
            val conn = connected.firstOrNull { it.peerId == e.id }
            val fm = Family.byId(e.id)
            val name = conn?.label ?: fm?.name?.takeIf { it.isNotBlank() } ?: "Teléfono con Enlace SOS"
            val state = when {
                conn != null -> "🟢 conectado" + (if (conn.rttMs >= 0) " · ${conn.rttMs} ms" else "")
                fm != null && Hub.isConnecting(fm.address) -> "conectando…"
                fm != null -> "toca para conectar"
                else -> "aún no conectado: búscalo en la lista de abajo"
            }
            val dev = fm?.let { f -> runCatching { a?.getRemoteDevice(f.address) }.getOrNull() }
            rows += Row.Item(name, "${Range.quality(e.rssi)} · $state", e.rssi, e.raw, dev, conn != null)
        }

        // Conectados que el radar no ve (su teléfono no emite BLE)
        connected.filter { c -> radar.none { it.id == c.peerId } }.forEach { c ->
            rows += Row.Item(c.label, "🟢 conectado" + (if (c.rttMs >= 0) " · ${c.rttMs} ms" else "") +
                " · su teléfono no emite señal de radar", null, null, c.device, true)
        }

        // Bluetooth clásico
        rows += Row.Header("🔍 Teléfonos cercanos",
            if (Hub.discovering) "Buscando… (solo aparecen los que están en modo visible)"
            else "Para conectar por primera vez: uno toca 'Hacerme visible' y el otro 'Buscar'")
        if (btOn) {
            val all = LinkedHashMap<String, Pair<BluetoothDevice, Found?>>()
            runCatching {
                a?.bondedDevices?.forEach { d -> if (isPhoneLike(d)) all[d.address] = d to null }
            }
            val now = System.currentTimeMillis()
            found.values.filter { now - it.lastSeen < 90_000 }.forEach { all[it.device.address] = it.device to it }
            all.values
                .sortedWith(compareByDescending<Pair<BluetoothDevice, Found?>> { Hub.isConnected(it.first.address) }
                    .thenByDescending { it.second?.rssi ?: -200.0 })
                .forEach { (d, f) ->
                    val isConn = Hub.isConnected(d.address)
                    val tags = buildList {
                        if (isConn) add("🟢 conectado")
                        else if (Hub.isConnecting(d.address)) add("conectando…")
                        if (Family.byAddress(d.address) != null) add("familia")
                        if (d.bondState == BluetoothDevice.BOND_BONDED) add("emparejado")
                        if (f == null) add("no detectado ahora")
                    }
                    rows += Row.Item(Hub.label(d), tags.joinToString(" · ").ifEmpty { "toca para conectar" },
                        f?.rssi, f?.raw, d, isConn)
                }
            if (all.isEmpty()) rows += Row.Item("Todavía no hay teléfonos", "Toca 'Buscar'.", null, null, null, false)
        }
        adapter.submit(rows)
    }

    private fun isPhoneLike(d: BluetoothDevice): Boolean {
        val major = runCatching { d.bluetoothClass?.majorDeviceClass }.getOrNull() ?: return true
        return major == BluetoothClass.Device.Major.PHONE ||
            major == BluetoothClass.Device.Major.COMPUTER ||
            major == BluetoothClass.Device.Major.MISC ||
            major == BluetoothClass.Device.Major.UNCATEGORIZED
    }

    private fun onItemClick(r: Row.Item) {
        val d = r.device ?: return
        if (r.connected) {
            MaterialAlertDialogBuilder(act)
                .setTitle(r.title)
                .setMessage("Estás conectado. Los mensajes que escribas le llegan y él/ella los reenvía a otros que tenga conectados.")
                .setPositiveButton("OK", null)
                .setNegativeButton("Desconectar") { _, _ -> Hub.disconnect(d.address) }
                .show()
        } else {
            if (!act.ensureReady()) return
            Hub.connect(d)
        }
    }

    private fun onItemLongClick(r: Row.Item): Boolean {
        val raw = r.raw
        val options = ArrayList<Pair<String, () -> Unit>>()
        if (raw != null) {
            options += "Calibrar: estamos a 1 metro ahora" to {
                Range.calibrate(r.rssi?.roundToInt() ?: raw)
                act.toast("Calibrado. Las distancias ahora serán más precisas con teléfonos parecidos.")
                rebuild()
            }
        }
        options += "Restablecer calibración" to { Range.resetCalibration(); rebuild() }
        r.device?.let { d ->
            if (Family.byAddress(d.address) != null) {
                options += "Quitar de mi familia (no reconectar sola)" to {
                    Family.remove(d.address)
                    Hub.disconnect(d.address)
                    rebuild()
                }
            }
        }
        MaterialAlertDialogBuilder(act)
            .setTitle(r.title)
            .setItems(options.map { it.first }.toTypedArray()) { _, which -> options[which].second() }
            .show()
        return true
    }

    private inner class RowAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var rows: List<Row> = emptyList()

        fun submit(newRows: List<Row>) {
            rows = newRows
            notifyDataSetChanged()
        }

        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val layout = if (viewType == 0) R.layout.item_header else R.layout.item_device
            val v = LayoutInflater.from(parent.context).inflate(layout, parent, false)
            return object : RecyclerView.ViewHolder(v) {}
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            val v = h.itemView
            when (val r = rows[position]) {
                is Row.Header -> {
                    v.findViewById<TextView>(R.id.hTitle).text = r.title
                    v.findViewById<TextView>(R.id.hSub).text = r.sub
                }
                is Row.Item -> {
                    v.findViewById<TextView>(R.id.devName).text = r.title
                    v.findViewById<TextView>(R.id.devDetail).text = r.detail
                    val box = v.findViewById<View>(R.id.devRangeBox)
                    box.isVisible = r.rssi != null
                    r.rssi?.let { rssi ->
                        v.findViewById<TextView>(R.id.devDistance).apply {
                            text = Range.distanceText(rssi)
                            setTextColor(Range.color(rssi))
                        }
                        v.findViewById<ProgressBar>(R.id.devSignal).apply {
                            progress = Range.percent(rssi)
                            progressTintList = ColorStateList.valueOf(Range.color(rssi))
                        }
                    }
                    v.setOnClickListener { onItemClick(r) }
                    v.setOnLongClickListener { onItemLongClick(r) }
                }
            }
        }
    }
}
