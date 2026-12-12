package com.enlacesos.app

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** Linterna que parpadea S.O.S. en código Morse ( · · ·  — — —  · · · ). */
object Torch {
    @Volatile private var running = false
    val on: Boolean get() = running

    fun toggle(ctx: Context): Boolean {
        if (running) running = false else start(ctx)
        return running
    }

    fun stop() {
        running = false
    }

    private fun start(ctx: Context) {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val id = try {
            cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            null
        } ?: return
        running = true
        thread(name = "torch") {
            val u = 220L
            try {
                while (running) {
                    for (c in "...---...") {
                        if (!running) break
                        set(cm, id, true)
                        Thread.sleep(if (c == '.') u else u * 3)
                        set(cm, id, false)
                        Thread.sleep(u)
                    }
                    Thread.sleep(u * 6)
                }
            } catch (_: InterruptedException) {
            }
            set(cm, id, false)
        }
    }

    private fun set(cm: CameraManager, id: String, on: Boolean) {
        try {
            cm.setTorchMode(id, on)
        } catch (_: Exception) {
        }
    }
}

/** Sirena fuerte (sube y baja de tono) por el canal de alarma. */
object Siren {
    private var track: AudioTrack? = null
    val on: Boolean get() = track != null

    fun toggle(): Boolean {
        if (on) stop() else start()
        return on
    }

    private fun start() {
        try {
            val sr = 22050
            val n = sr * 2 // ciclo de 2 s
            val buf = ShortArray(n)
            var phase = 0.0
            for (i in 0 until n) {
                val f = 800 + 500 * sin(2 * PI * i / n)
                phase += 2 * PI * f / sr
                buf[i] = (sin(phase) * 30000).toInt().toShort()
            }
            val t = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(n * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(buf, 0, n)
            t.setLoopPoints(0, n, -1)
            t.play()
            track = t
        } catch (_: Exception) {
            track = null
        }
    }

    fun stop() {
        track?.let {
            runCatching { it.stop() }
            it.release()
        }
        track = null
    }
}
