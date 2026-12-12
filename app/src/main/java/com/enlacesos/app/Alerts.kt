package com.enlacesos.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Notificaciones, alarma de SOS y vibración. */
object Alerts {
    const val CH_SOS = "sos_v1"
    const val CH_MSG = "msg_v1"
    const val CH_SVC = "svc_v1"

    private val main = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    @Volatile var alarmActive = false
        private set
    @Volatile var alarmFrom: Msg? = null
        private set
    private var appCtx: Context? = null
    private val autoStop = Runnable { appCtx?.let { stopAlarm(it) } }

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_SOS, "Alertas SOS", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Cuando un familiar pide ayuda"
            enableVibration(true)
            setBypassDnd(true)
        })
        nm.createNotificationChannel(NotificationChannel(CH_MSG, "Mensajes", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Mensajes y avisos de conexión"
        })
        nm.createNotificationChannel(NotificationChannel(CH_SVC, "Conexión activa", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Mantiene la red Bluetooth funcionando con la pantalla apagada"
        })
    }

    fun onIncoming(ctx: Context, m: Msg) {
        when (m.type) {
            MsgType.SOS -> {
                main.post { startAlarm(ctx, m) }
                notify(ctx, CH_SOS, 100, "🆘 SOS de ${m.fromName}", Fmt.body(m), urgent = true)
            }
            MsgType.TEXT, MsgType.STATUS, MsgType.LOCATION ->
                if (!MainActivity.visible) notify(ctx, CH_MSG, 200 + (m.fromId.hashCode() and 0xFF), m.fromName, Fmt.body(m))
            else -> Unit
        }
    }

    fun notify(ctx: Context, channel: String, id: Int, title: String, text: String, urgent: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val intent = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(ctx, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_sos)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
        if (urgent) b.setCategory(NotificationCompat.CATEGORY_ALARM).setColor(0xFFE53935.toInt())
        try {
            NotificationManagerCompat.from(ctx).notify(id, b.build())
        } catch (_: SecurityException) {
        }
    }

    fun startAlarm(ctx: Context, m: Msg) {
        alarmFrom = m
        appCtx = ctx.applicationContext
        main.removeCallbacks(autoStop)
        main.postDelayed(autoStop, 120_000)   // se apaga sola a los 2 minutos
        if (alarmActive) return
        alarmActive = true
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(ctx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        } catch (_: Exception) {
        }
        vibrate(ctx, longArrayOf(0, 900, 400, 900, 400, 900, 1200), repeat = 0)
    }

    fun stopAlarm(ctx: Context) {
        main.removeCallbacks(autoStop)
        alarmActive = false
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator(ctx)?.cancel() }
    }

    fun buzz(ctx: Context, ms: Long) = vibrate(ctx, longArrayOf(0, ms), repeat = -1)

    private fun vibrate(ctx: Context, pattern: LongArray, repeat: Int) {
        val v = vibrator(ctx) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createWaveform(pattern, repeat))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, repeat)
            }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator(ctx: Context): Vibrator? = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
}
