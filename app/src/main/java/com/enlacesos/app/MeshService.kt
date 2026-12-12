package com.enlacesos.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Servicio en primer plano: mantiene viva la red Bluetooth aunque cierres la app
 * o apagues la pantalla. Muestra una notificación fija con los conectados.
 */
class MeshService : Service(), Hub.Listener {

    companion object {
        const val ACTION_STOP = "com.enlacesos.app.STOP"
        private const val NOTIF_ID = 1
        @Volatile var running = false
            private set
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var receiverOn = false

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                BluetoothAdapter.STATE_ON -> Radar.restart()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    Radar.stop()
                    Hub.dropAll()
                }
            }
            updateNotification()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Hub.init(this)
        Alerts.createChannels(this)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIF_ID, build())
            }
        } catch (e: Exception) {
            stopSelf()
            return
        }
        running = true
        Hub.addListener(this)
        Hub.start()
        Radar.start()
        ContextCompat.registerReceiver(this, btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverOn = true
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "EnlaceSOS:red").apply {
                setReferenceCounted(false)
                acquire(12 * 60 * 60 * 1000L)
            }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        wakeLock?.acquire(12 * 60 * 60 * 1000L)
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        if (receiverOn) runCatching { unregisterReceiver(btReceiver) }
        Hub.removeListener(this)
        Radar.stop()
        Hub.stop()
        Torch.stop()
        Siren.stop()
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    override fun onPeersChanged() = updateNotification()

    private fun updateNotification() {
        try {
            NotificationManagerCompat.from(this).notify(NOTIF_ID, build())
        } catch (_: SecurityException) {
        }
    }

    private fun build(): Notification {
        val peers = if (Hub.isInitialized) Hub.connectedPeers() else emptyList()
        val btOn = Hub.isInitialized && Hub.adapter?.isEnabled == true
        val text = when {
            !btOn -> "El Bluetooth está apagado"
            peers.isEmpty() -> "Esperando a tu familia por Bluetooth…"
            else -> "Conectado con: " + peers.joinToString { it.label }
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, MeshService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, Alerts.CH_SVC)
            .setSmallIcon(R.drawable.ic_radar)
            .setContentTitle(if (peers.isEmpty()) "Enlace SOS activo" else "Enlace SOS · ${peers.size} conectado(s)")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Apagar", stop)
            .build()
    }
}
