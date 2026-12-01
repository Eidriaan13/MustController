package com.adri.lovetoy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

/** Escucha el audio (del movil o del microfono) y manda la vibracion al juguete. */
class CaptureService : Service() {

    companion object {
        @Volatile var running = false
        @Volatile var level = 0f
        @Volatile var step = 0
        @Volatile var beat = false
        @Volatile var message = ""
        const val CH = "lovetoy"
        const val SR = 44100
    }

    private var thread: Thread? = null
    @Volatile private var stopFlag = false
    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var tx: ToyTx? = null
    private var cleaned = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { shutdown(); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY

        val useMic = intent?.getBooleanExtra("mic", false) ?: false
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH, "LoveToy", NotificationManager.IMPORTANCE_LOW))
        val notif = Notification.Builder(this, CH)
            .setContentTitle("LoveToy")
            .setContentText("Sincronizando con el audio")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setOngoing(true)
            .build()
        val type = if (useMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        else ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        try {
            startForeground(1, notif, type)
        } catch (e: Exception) {
            message = "No se pudo iniciar: ${e.message}"
            stopSelf(); return START_NOT_STICKY
        }

        try {
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SR)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val rec: AudioRecord
            if (useMic) {
                val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(maxOf(min, 16384))
                    .build()
            } else {
                val code = intent?.getIntExtra("code", 0) ?: 0
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent?.getParcelableExtra("data", Intent::class.java)
                else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
                if (data == null) { message = "Falta el permiso de captura"; shutdown(); return START_NOT_STICKY }
                val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val p = mgr.getMediaProjection(code, data)
                p.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() { shutdown() }
                }, Handler(Looper.getMainLooper()))
                projection = p
                val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                rec = AudioRecord.Builder()
                    .setAudioPlaybackCaptureConfig(cfg)
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(32768)
                    .build()
            }
            record = rec
        } catch (e: Exception) {
            message = "No se pudo abrir el audio: ${e.message}"
            shutdown(); return START_NOT_STICKY
        }

        val toy = ToyTx(this)
        tx = toy
        toy.start()
        running = true
        stopFlag = false
        cleaned = false
        message = if (useMic) "Escuchando el micrófono" else "Escuchando el audio del móvil"
        thread = Thread { loop() }.also { it.start() }
        return START_NOT_STICKY
    }

    private fun loop() {
        val rec = record ?: return
        val toy = tx ?: return
        val an = Analyzer(SR)
        val hop = 1024
        val buf = ShortArray(hop)
        val win = FloatArray(2048)
        var last = -1
        var silentMs = 0.0
        try {
            rec.startRecording()
            while (!stopFlag) {
                val r = rec.read(buf, 0, hop)
                if (r < 0) break
                if (r == 0) continue
                System.arraycopy(win, hop, win, 0, hop)
                var peak = 0
                for (i in 0 until hop) {
                    val s = if (i < r) buf[i].toInt() else 0
                    if (s > peak) peak = s else if (-s > peak) peak = -s
                    win[hop + i] = s / 32768f
                }
                val dt = hop.toDouble() / SR
                val lvl = an.process(win, dt)
                var st = Math.round(lvl * 9).toInt()
                if (st < 0) st = 0
                if (st > 9) st = 9
                level = lvl.toFloat(); step = st; beat = an.beat
                if (st != last) { toy.send(Codes.LADDER[st]); last = st }
                // aviso si la fuente esta en silencio total (app que bloquea la captura)
                if (peak < 4) silentMs += dt * 1000 else silentMs = 0.0
                val err = toy.error
                message = when {
                    err != null -> err
                    silentMs > 4000 -> "No llega audio. Si es Spotify u otra app que lo bloquea, prueba el micrófono."
                    else -> if (record != null) "Sincronizando" else ""
                }
            }
        } catch (e: Exception) {
            message = "Error de audio: ${e.message}"
        } finally {
            stopSelfSafe()
        }
    }

    private fun stopSelfSafe() {
        Handler(Looper.getMainLooper()).post { shutdown() }
    }

    private fun shutdown() {
        stopFlag = true
        cleanup()
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    @Synchronized
    private fun cleanup() {
        if (cleaned) return
        cleaned = true
        running = false
        level = 0f; step = 0; beat = false
        try { record?.stop() } catch (_: Exception) {}
        try { record?.release() } catch (_: Exception) {}
        record = null
        try { projection?.stop() } catch (_: Exception) {}
        projection = null
        tx?.stop()
        tx = null
    }

    override fun onDestroy() {
        stopFlag = true
        cleanup()
        super.onDestroy()
    }
}
