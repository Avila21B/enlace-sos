package com.enlacesos.app

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import kotlin.math.roundToInt

/** Pestaña de emergencia: botón SOS, mensajes rápidos, linterna, sirena y ficha médica. */
class SosTab(private val act: MainActivity, root: View) : Hub.Listener {
    private val btnSos: TextView = root.findViewById(R.id.btnSos)
    private val locText: TextView = root.findViewById(R.id.sosLocation)
    private val medInfo: EditText = root.findViewById(R.id.medInfo)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var torchBtn: MaterialButton
    private lateinit var sirenBtn: MaterialButton
    private var countdown = 0
    private var fired = false

    private val tick = object : Runnable {
        override fun run() {
            if (countdown <= 0) {
                fired = true
                btnSos.text = "ENVIADO"
                act.sendSos()
                handler.postDelayed({ btnSos.text = "SOS" }, 3000)
                return
            }
            btnSos.text = countdown.toString()
            Alerts.buzz(act, 60)
            countdown--
            handler.postDelayed(this, 600)
        }
    }

    private val locTicker = object : Runnable {
        override fun run() {
            updateLocation()
            handler.postDelayed(this, 2000)
        }
    }

    init {
        setupSosButton()

        val quick = listOf(
            "✅ Estoy bien",
            "🆘 Necesito ayuda",
            "🩹 Estoy herido/a",
            "🧱 Estoy atrapado/a",
            "🏃 Voy hacia ustedes",
            "❓ ¿Dónde están?",
            "🏠 Estoy en el punto de encuentro",
            "🔋 Me queda poca batería",
        )
        grid(root.findViewById(R.id.quickContainer), quick.map { t -> t to { act.sendQuick(t) } })

        val tools = grid(root.findViewById(R.id.toolsContainer), listOf(
            "🔦 Linterna SOS" to { torchBtn.text = if (Torch.toggle(act)) "🔦 Apagar linterna" else "🔦 Linterna SOS" },
            "📢 Sirena" to { sirenBtn.text = if (Siren.toggle()) "📢 Apagar sirena" else "📢 Sirena" },
            "📍 Enviar mi ubicación" to { act.sendLocation() },
            "🔕 Detener alarma" to { Alerts.stopAlarm(act) },
        ))
        torchBtn = tools[0]
        sirenBtn = tools[1]

        // Números de emergencia de Perú. Cámbialos si estás en otro país.
        grid(root.findViewById(R.id.phonesContainer), listOf(
            "👮 Policía 105" to { dial("105") },
            "🚒 Bomberos 116" to { dial("116") },
            "🚑 SAMU 106" to { dial("106") },
            "📞 Otro número" to { dial("") },
        ))

        medInfo.setText(Hub.prefs().getString("medInfo", ""))
        root.findViewById<MaterialButton>(R.id.btnMed).setOnClickListener {
            val t = medInfo.text.toString().trim()
            saveMed()
            if (t.isEmpty()) {
                act.toast("Escribe primero tus datos médicos")
                return@setOnClickListener
            }
            act.sendQuick("🩺 Ficha médica: $t")
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupSosButton() {
        btnSos.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    fired = false
                    countdown = 3
                    handler.removeCallbacks(tick)
                    handler.post(tick)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    handler.removeCallbacks(tick)
                    if (!fired) {
                        btnSos.text = "SOS"
                        if (e.actionMasked == MotionEvent.ACTION_UP) {
                            v.performClick()
                            act.toast("Mantén presionado hasta que llegue a cero")
                        }
                    }
                    true
                }
                else -> false
            }
        }
    }

    fun resume() {
        handler.removeCallbacks(locTicker)
        handler.post(locTicker)
        torchBtn.text = if (Torch.on) "🔦 Apagar linterna" else "🔦 Linterna SOS"
        sirenBtn.text = if (Siren.on) "📢 Apagar sirena" else "📢 Sirena"
    }

    fun pause() {
        handler.removeCallbacks(locTicker)
        handler.removeCallbacks(tick)
        if (!fired) btnSos.text = "SOS"
        saveMed()
    }

    private fun saveMed() {
        Hub.prefs().edit().putString("medInfo", medInfo.text.toString().trim()).apply()
    }

    private fun updateLocation() {
        val l = Loc.last
        val peers = Hub.connectedPeers().size
        val who = if (peers == 0) "⚠️ Nadie conectado: tu alerta se entregará apenas alguien se conecte."
        else "Tu alerta llegará a $peers persona(s) conectada(s) y a quienes ellos tengan conectados."
        locText.text = when {
            !Loc.hasPermission(act) -> "Sin permiso de ubicación: las alertas irán sin coordenadas.\n$who"
            l == null && !Loc.gpsEnabled(act) -> "📍 El GPS está apagado. Actívalo en los ajustes rápidos del teléfono.\n$who"
            l == null -> "📍 Buscando señal GPS… (funciona sin internet, mejor al aire libre)\n$who"
            else -> {
                val age = Loc.ageSec()
                val ageText = if (age < 60) "hace $age s" else "hace ${age / 60} min"
                String.format(java.util.Locale.US, "📍 %.5f, %.5f", l.latitude, l.longitude) +
                    " (±${l.accuracy.roundToInt()} m, $ageText)\n$who"
            }
        }
    }

    private fun dial(number: String) {
        val uri = Uri.parse(if (number.isEmpty()) "tel:" else "tel:$number")
        runCatching { act.startActivity(Intent(Intent.ACTION_DIAL, uri)) }
    }

    /** Crea botones en filas de dos. */
    private fun grid(container: LinearLayout, items: List<Pair<String, () -> Unit>>): List<MaterialButton> {
        val made = ArrayList<MaterialButton>()
        val m = (4 * act.resources.displayMetrics.density).roundToInt()
        items.chunked(2).forEach { pair ->
            val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEach { (label, fn) ->
                val b = MaterialButton(act, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = label
                    isAllCaps = false
                    setTextColor(act.getColor(R.color.text))
                    setOnClickListener { fn() }
                }
                row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(m, m, m, m)
                })
                made += b
            }
            if (pair.size == 1) row.addView(View(act), LinearLayout.LayoutParams(0, 0, 1f))
            container.addView(row)
        }
        return made
    }
}
