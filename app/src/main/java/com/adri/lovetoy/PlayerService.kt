package com.adri.lovetoy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Reproduce una cancion de la biblioteca y manda al juguete su mapa de vibracion, adelantado lo justo. */
class PlayerService : Service() {

    companion object {
        @Volatile var instance: PlayerService? = null
        @Volatile var active = false
        @Volatile var playing = false
        @Volatile var title = ""
        @Volatile var step = 0
        @Volatile var posMs = 0
        @Volatile var durMs = 0
        @Volatile var message = ""
        const val CH = "lovetoy_player"

        /** Recalcula la vibracion con los ajustes actuales (sin cortar la cancion). */
        fun refresh() { instance?.recompute() }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var mp: MediaPlayer? = null
    private var map: SongMap? = null
    private var steps = ByteArray(0)
    private var tx: ToyTx? = null
    private var last = -1

    override fun onBind(intent: Intent?): IBinder? = null

    private val tick = object : Runnable {
        override fun run() {
            val p = mp ?: return
            try {
                val pos = p.currentPosition
                posMs = pos
                playing = p.isPlaying
                val m = map
                if (m != null && playing) {
                    val idx = ((pos + Cfg.advance) / m.hopMs).toInt()
                    val s = if (idx >= 0 && idx < steps.size) steps[idx].toInt() else 0
                    step = s
                    if (s != last) { tx?.send(Codes.LADDER[s]); last = s }
                } else if (!playing) {
                    step = 0
                    if (last != 0) { tx?.send(Codes.STOP); last = 0 }
                }
                val err = tx?.error
                if (err != null) message = err
            } catch (_: Exception) {}
            handler.postDelayed(this, 15)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "play" -> startPlayback(intent?.getStringExtra("id") ?: "")
            "toggle" -> if (active) toggle() else stopSelf()
            "seek" -> if (active) { mp?.seekTo(intent?.getIntExtra("ms", 0) ?: 0); last = -1 } else stopSelf()
            "stop" -> shutdown()
            else -> if (!active) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun toggle() {
        val p = mp ?: return
        try { if (p.isPlaying) p.pause() else p.start() } catch (_: Exception) {}
    }

    fun recompute() {
        val m = map ?: return
        steps = Render.steps(m)
    }

    private fun startPlayback(id: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "LoveToy reproductor", NotificationManager.IMPORTANCE_LOW))
        val notif = Notification.Builder(this, CH)
            .setContentTitle("LoveToy")
            .setContentText("Reproduciendo con vibración")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        try {
            startForeground(2, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: Exception) {
            message = "No se pudo iniciar: ${e.message}"
            stopSelf(); return
        }

        handler.removeCallbacks(tick)
        try { mp?.release() } catch (_: Exception) {}
        mp = null

        val m = Library.load(this, id)
        if (m == null) { message = "No encuentro esa canción"; shutdown(); return }
        map = m
        steps = Render.steps(m)
        title = m.title
        durMs = m.durationMs.toInt()
        message = ""
        last = -1
        try {
            val p = MediaPlayer()
            p.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            p.setDataSource(this, Uri.parse(m.uri))
            p.prepare()
            p.setOnCompletionListener { }
            p.start()
            mp = p
        } catch (e: Exception) {
            message = "No se pudo abrir el audio. ¿Sigue el archivo en el móvil? (${e.message})"
            shutdown(); return
        }
        if (tx == null) { tx = ToyTx(this).also { it.start() } }
        active = true
        instance = this
        handler.post(tick)
    }

    private fun shutdown() {
        handler.removeCallbacks(tick)
        try { mp?.stop() } catch (_: Exception) {}
        try { mp?.release() } catch (_: Exception) {}
        mp = null
        tx?.stop()
        tx = null
        active = false
        playing = false
        step = 0
        instance = null
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (active) shutdown()
        super.onDestroy()
    }
}
