package com.enlacesos.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

@SuppressLint("MissingPermission")
class MainActivity : AppCompatActivity(), Hub.Listener {

    companion object {
        @Volatile var visible = false
    }

    private lateinit var toolbar: MaterialToolbar
    private lateinit var nav: BottomNavigationView
    private lateinit var tabs: Map<Int, View>
    private lateinit var chat: ChatTab
    private lateinit var nearby: NearbyTab
    private lateinit var sos: SosTab
    private var alarmDialog: AlertDialog? = null
    private var asked = false

    private val permLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { afterPermissions() }
    private val enableBtLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { startMesh() }
    private val visibleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
            if (r.resultCode > 0) {
                toast("Tu teléfono es visible por ${r.resultCode / 60} min. Pide a tu familiar que toque 'Buscar'.")
            }
        }

    // ------------------------------------------------------------------ ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        Hub.init(this)
        Alerts.createChannels(this)

        toolbar = findViewById(R.id.toolbar)
        nav = findViewById(R.id.bottomNav)
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val keyboard = insets.isVisible(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, if (keyboard) ime.bottom else bars.bottom)
            nav.isVisible = !keyboard
            WindowInsetsCompat.CONSUMED
        }

        toolbar.inflateMenu(R.menu.main_menu)
        toolbar.setOnMenuItemClickListener { onMenu(it.itemId); true }

        tabs = mapOf(
            R.id.nav_chat to findViewById<View>(R.id.tabChat),
            R.id.nav_nearby to findViewById<View>(R.id.tabNearby),
            R.id.nav_sos to findViewById<View>(R.id.tabSos),
        )
        chat = ChatTab(this, tabs.getValue(R.id.nav_chat))
        nearby = NearbyTab(this, tabs.getValue(R.id.nav_nearby))
        sos = SosTab(this, tabs.getValue(R.id.nav_sos))

        nav.setOnItemSelectedListener { showTab(it.itemId, fromNav = true); true }
        showTab(R.id.nav_chat)

        if (Hub.myName.isBlank()) askName(first = true) { requestPerms() } else requestPerms()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        listOf(this, chat, nearby, sos).forEach { Hub.addListener(it) }
        nearby.register()
        if (Loc.hasPermission(this)) Loc.start(this)
        sos.resume()
        chat.reload()
        updateSubtitle()
        if (hasRequiredPerms() && !MeshService.running) startMesh()
        if (Alerts.alarmActive) Alerts.alarmFrom?.let { showAlarmDialog(it) }
    }

    override fun onPause() {
        visible = false
        listOf(this, chat, nearby, sos).forEach { Hub.removeListener(it) }
        nearby.unregister()
        sos.pause()
        Loc.stop()
        super.onPause()
    }

    // ------------------------------------------------------------------ pestañas y menú

    fun showTab(id: Int, fromNav: Boolean = false) {
        tabs.forEach { (k, v) -> v.isVisible = k == id }
        nearby.onShown(id == R.id.nav_nearby)
        if (!fromNav && nav.selectedItemId != id) nav.selectedItemId = id
    }

    private fun onMenu(id: Int) {
        when (id) {
            R.id.menu_help -> showHelp()
            R.id.menu_name -> askName(first = false) {}
            R.id.menu_visible -> makeVisible()
            R.id.menu_clear -> MaterialAlertDialogBuilder(this)
                .setTitle("¿Borrar el historial?")
                .setMessage("Se borran los mensajes de este teléfono. Los demás conservan los suyos.")
                .setPositiveButton("Borrar") { _, _ ->
                    Hub.clearHistory()
                    chat.reload()
                }
                .setNegativeButton("Cancelar", null)
                .show()
            R.id.menu_off -> MaterialAlertDialogBuilder(this)
                .setTitle("¿Apagar Enlace SOS?")
                .setMessage("Dejarás de recibir mensajes y alertas de tu familia hasta que vuelvas a abrir la app.")
                .setPositiveButton("Apagar") { _, _ ->
                    stopService(Intent(this, MeshService::class.java))
                    finishAffinity()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun askName(first: Boolean, then: () -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(Hub.myName)
            hint = "Ej.: Mamá, Papá, Lucía"
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (first) "¿Cómo te verá tu familia?" else "Cambiar mi nombre")
            .setMessage(if (first) "Este nombre aparecerá en los mensajes que envíes." else null)
            .setView(box)
            .setCancelable(!first)
            .setPositiveButton("Guardar") { _, _ ->
                val n = input.text.toString().trim().ifEmpty { Build.MODEL ?: "Yo" }
                Hub.setName(n)
                then()
            }
            .show()
    }

    private fun showHelp() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Cómo se usa")
            .setMessage(
                """
                1. Todos instalan Enlace SOS y le dan los permisos.
                2. La primera vez: uno toca "Hacerme visible" y el otro, en Alcance, toca "Buscar" y luego su nombre.
                3. Desde entonces se reconectan solos cada vez que estén cerca, aunque la app esté cerrada.
                4. Todo lo que escribas llega a todos los conectados. Si alguien está en medio, hace de puente y reenvía (relevo).
                5. Si alguien estaba lejos, al volver a conectarse recibe los mensajes de las últimas 2 horas.
                6. Pestaña Alcance: distancia aproximada a cada familiar y aviso si se están alejando.
                7. SOS: mantén presionado. Envía tu ubicación GPS y batería; en los otros teléfonos suena una alarma.

                No usa internet ni saldo. El GPS funciona sin internet.
                Alcance: unos 10–20 m entre paredes y 30–80 m al aire libre.
                """.trimIndent()
            )
            .setPositiveButton("Entendido", null)
            .show()
    }

    // ------------------------------------------------------------------ permisos y Bluetooth

    private fun requiredPerms(): List<String> {
        val p = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_CONNECT
            p += Manifest.permission.BLUETOOTH_ADVERTISE
        }
        return p
    }

    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    fun hasRequiredPerms() = requiredPerms().all { granted(it) }

    fun requestPerms() {
        val all = requiredPerms().toMutableList()
        if (Build.VERSION.SDK_INT >= 33) all += Manifest.permission.POST_NOTIFICATIONS
        val missing = all.filterNot { granted(it) }
        if (missing.isEmpty()) afterPermissions() else permLauncher.launch(missing.toTypedArray())
    }

    private fun afterPermissions() {
        if (!hasRequiredPerms()) {
            if (asked) return
            asked = true
            MaterialAlertDialogBuilder(this)
                .setTitle("Faltan permisos")
                .setMessage("Sin permiso de Bluetooth y ubicación la app no puede encontrar ni hablar con tu familia. Actívalos en los ajustes de la app.")
                .setPositiveButton("Abrir ajustes") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
                .setNegativeButton("Ahora no", null)
                .show()
            return
        }
        Loc.start(this)
        val a = Hub.adapter
        if (a == null) {
            toast("Este teléfono no tiene Bluetooth")
            return
        }
        if (!a.isEnabled) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } else {
            startMesh()
        }
    }

    /** Arranca el servicio que mantiene la red (aunque el Bluetooth esté apagado, espera a que se encienda). */
    private fun startMesh() {
        if (!hasRequiredPerms()) return
        ContextCompat.startForegroundService(this, Intent(this, MeshService::class.java))
        updateSubtitle()
    }

    /** true si hay permisos y Bluetooth encendido; si no, los pide. */
    fun ensureReady(): Boolean {
        if (!hasRequiredPerms()) {
            asked = false
            requestPerms()
            return false
        }
        val a = Hub.adapter ?: run {
            toast("Este teléfono no tiene Bluetooth")
            return false
        }
        if (!a.isEnabled) {
            enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            return false
        }
        return true
    }

    fun makeVisible() {
        if (!ensureReady()) return
        visibleLauncher.launch(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300)
        )
    }

    // ------------------------------------------------------------------ envíos de emergencia

    fun sendSos() {
        val m = Hub.newMsg(MsgType.SOS, "Necesito ayuda urgente", withLocation = true)
        Hub.send(m)
        Alerts.buzz(this, 500)
        reportDelivery()
        if (!m.hasLocation || Loc.ageSec() > 120) {
            Loc.awaitFix(this) {
                Hub.send(Hub.newMsg(MsgType.LOCATION, "Ubicación de mi SOS (actualizada)", withLocation = true))
            }
        }
    }

    fun sendLocation() {
        if (!Loc.hasPermission(this)) {
            requestPerms()
            return
        }
        if (Loc.last != null && Loc.ageSec() < 120) {
            Hub.send(Hub.newMsg(MsgType.LOCATION, "Mi ubicación", withLocation = true))
            reportDelivery()
        } else {
            toast("Buscando GPS… se enviará apenas haya señal (al aire libre es más rápido)")
            Loc.awaitFix(this) {
                Hub.send(Hub.newMsg(MsgType.LOCATION, "Mi ubicación", withLocation = true))
            }
        }
    }

    fun sendQuick(text: String) {
        Hub.send(Hub.newMsg(MsgType.STATUS, text, withLocation = Loc.last != null))
        reportDelivery()
    }

    private fun reportDelivery() {
        val n = Hub.connectedPeers().size
        toast(
            if (n == 0) "Nadie conectado ahora. Se entregará solo cuando alguien se conecte."
            else "Enviado a $n conectado(s)"
        )
    }

    fun openMap(m: Msg) {
        val lat = m.lat ?: return
        val lon = m.lon ?: return
        val uri = Uri.parse("geo:$lat,$lon?q=$lat,$lon(${Uri.encode(m.fromName)})")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            toast("No hay app de mapas. Coordenadas: $lat, $lon")
        }
    }

    // ------------------------------------------------------------------ eventos de la red

    override fun onPeersChanged() = updateSubtitle()

    override fun onInfo(text: String) = toast(text)

    override fun onMessage(m: Msg) {
        if (m.type == MsgType.SOS && m.fromId != Hub.myId) showAlarmDialog(m)
    }

    private fun showAlarmDialog(m: Msg) {
        alarmDialog?.dismiss()
        val b = MaterialAlertDialogBuilder(this)
            .setTitle("🆘 ALERTA de ${m.fromName}")
            .setMessage(Fmt.body(m) + "\n\n" + Fmt.meta(m))
            .setCancelable(false)
            .setPositiveButton("Detener alarma") { _, _ -> Alerts.stopAlarm(this) }
        if (m.hasLocation) {
            b.setNeutralButton("Ver en mapa") { _, _ ->
                Alerts.stopAlarm(this)
                openMap(m)
            }
        }
        alarmDialog = b.show()
    }

    private fun updateSubtitle() {
        val a = Hub.adapter
        val n = Hub.connectedPeers().size
        toolbar.subtitle = when {
            a == null -> "Sin Bluetooth"
            !a.isEnabled -> "⚠️ Bluetooth apagado"
            n == 0 -> "🔴 Sin conexiones · ${Hub.myName}"
            else -> "🟢 $n conectado(s) · ${Hub.myName}"
        }
    }

    fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
