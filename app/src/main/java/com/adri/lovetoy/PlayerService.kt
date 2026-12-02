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

/**
 * Reproduce canciones de la biblioteca (con cola, bucle y aleatorio) y manda al juguete
 * el mapa de vibracion de cada una, adelantado los milisegundos del ajuste.
 */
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
        @Volatile var queueIds: List<String> = emptyList()
        @Volatile var queueTitles: List<String> = emptyList()
        @Volatile var index = 0
        @Volatile var loopMode = 0      // 0 sin bucle, 1 repetir cancion, 2 repetir cola
        @Volatile var shuffle = false
        @Volatile var queueVersion = 0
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
    private var cal = false
    private var foreground = false
    private val base = ArrayList<String>()
    private val order = ArrayList<String>()
    private val titles = HashMap<String, String>()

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
                    val adv = if (m.id.startsWith("pat:")) 0 else Cfg.advance
                    var idx = ((pos + adv) / m.hopMs).toInt()
                    if (cal && steps.isNotEmpty()) idx = ((idx % steps.size) + steps.size) % steps.size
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
        val i = intent
        if (i == null) { if (!active) stopSelf(); return START_NOT_STICKY }
        val act = i.action
        if (act == "playq" || act == "enqueue" || act == "playcal") ensureForeground()
        when (act) {
            "playq" -> {
                val ids = i.getStringArrayExtra("ids") ?: emptyArray()
                if (ids.isEmpty()) { if (!active) stopSelf() } else {
                    val start = i.getIntExtra("start", 0).coerceIn(0, ids.size - 1)
                    shuffle = i.getBooleanExtra("shuffle", shuffle)
                    startQueue(ids.toList(), start)
                }
            }
            "enqueue" -> {
                val id = i.getStringExtra("id") ?: ""
                if (id.isEmpty()) { if (!active) stopSelf() }
                else if (!active || order.isEmpty()) startQueue(listOf(id), 0)
                else { base.add(id); order.add(id); loadTitles(); publishQueue() }
            }
            "playcal" -> {
                base.clear(); order.clear(); base.add(Calibration.ID); order.add(Calibration.ID)
                index = 0; publishQueue(); startTrack(Calibration.ID)
            }
            "next" -> if (active) next() else stopSelf()
            "prev" -> if (active) prev() else stopSelf()
            "jump" -> if (active) {
                val k = i.getIntExtra("idx", -1)
                if (k >= 0 && k < order.size) { index = k; publishQueue(); startTrack(order[index]) }
            } else stopSelf()
            "remove" -> if (active) removeAt(i.getIntExtra("idx", -1)) else stopSelf()
            "loop" -> { loopMode = (loopMode + 1) % 3; if (!active) stopSelf() }
            "shuffle" -> { toggleShuffle(); if (!active) stopSelf() }
            "toggle" -> if (active) toggle() else stopSelf()
            "seek" -> if (active) { mp?.seekTo(i.getIntExtra("ms", 0)); last = -1 } else stopSelf()
            "stop" -> shutdown()
            else -> if (!active) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun ensureForeground() {
        if (foreground) return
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
            foreground = true
        } catch (e: Exception) {
            message = "No se pudo iniciar: ${e.message}"
            stopSelf()
        }
    }

    private fun loadTitles() {
        for (m in Library.list(this)) titles[m.id] = m.title
        titles[Calibration.ID] = "Prueba de sincronía"
        for (k in Patterns.all.indices) titles[Patterns.id(k)] = "Vibración: " + Patterns.all[k].name
    }

    private fun publishQueue() {
        queueIds = order.toList()
        queueTitles = order.map { titles[it] ?: it }
        queueVersion++
    }

    private fun startQueue(ids: List<String>, start: Int) {
        base.clear(); base.addAll(ids)
        loadTitles()
        order.clear()
        if (shuffle) {
            order.add(ids[start])
            order.addAll(ids.filterIndexed { k, _ -> k != start }.shuffled())
            index = 0
        } else {
            order.addAll(ids)
            index = start
        }
        publishQueue()
        startTrack(order[index])
    }

    private fun toggleShuffle() {
        shuffle = !shuffle
        if (order.isEmpty()) return
        val cur = order[index]
        if (shuffle) {
            val rest = order.filterIndexed { k, _ -> k != index }.shuffled()
            order.clear(); order.add(cur); order.addAll(rest)
            index = 0
        } else {
            order.clear(); order.addAll(base)
            index = order.indexOf(cur).coerceAtLeast(0)
        }
        publishQueue()
    }

    private fun removeAt(k: Int) {
        if (k < 0 || k >= order.size) return
        val id = order.removeAt(k)
        base.remove(id)
        if (order.isEmpty()) { shutdown(); return }
        if (k < index) {
            index--
            publishQueue()
        } else if (k == index) {
            if (index >= order.size) index = order.size - 1
            publishQueue()
            startTrack(order[index])
        } else publishQueue()
    }

    private fun next() {
        if (index + 1 < order.size) { index++; publishQueue(); startTrack(order[index]) }
        else if (order.size > 1 || loopMode == 2) { index = 0; publishQueue(); startTrack(order[0]) }
        else mp?.seekTo(0)
    }

    private fun prev() {
        if (posMs > 3000 || index == 0) { mp?.seekTo(0); last = -1 }
        else { index--; publishQueue(); startTrack(order[index]) }
    }

    private fun onTrackEnd() {
        if (loopMode == 1) {
            try { mp?.seekTo(0); mp?.start() } catch (_: Exception) {}
            last = -1
            return
        }
        if (index + 1 < order.size) {
            index++; publishQueue(); startTrack(order[index])
        } else if (loopMode == 2 && order.isNotEmpty()) {
            if (shuffle) {
                val cur = order[index]
                val rest = order.filter { it != cur }.shuffled()
                order.clear(); order.addAll(rest); order.add(cur)
            }
            index = 0; publishQueue(); startTrack(order[0])
        } else {
            playing = false
            step = 0
            tx?.send(Codes.STOP); last = 0
        }
    }

    private fun toggle() {
        val p = mp ?: return
        try { if (p.isPlaying) p.pause() else p.start() } catch (_: Exception) {}
    }

    fun recompute() {
        val m = map ?: return
        if (cal) return
        steps = Render.steps(m)
    }

    private fun skipOrStop() {
        if (index + 1 < order.size) { index++; publishQueue(); startTrack(order[index]) } else shutdown()
    }

    private fun startTrack(id: String) {
        ensureForeground()
        handler.removeCallbacks(tick)
        try { mp?.release() } catch (_: Exception) {}
        mp = null

        val m: SongMap?
        if (id == Calibration.ID) {
            m = Calibration.map(this); steps = Calibration.steps(); cal = true
        } else if (id.startsWith("pat:")) {
            val k = Patterns.index(id)
            m = if (k in Patterns.all.indices) Patterns.map(this, k) else null
            if (m != null) steps = Patterns.steps(k)
            cal = true
        } else {
            m = Library.load(this, id); cal = false
            if (m != null) steps = Render.steps(m)
        }
        if (m == null) { message = "No encuentro esa canción"; skipOrStop(); return }
        map = m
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
            p.isLooping = cal
            p.setOnCompletionListener { onTrackEnd() }
            p.prepare()
            durMs = p.duration
            p.start()
            mp = p
        } catch (e: Exception) {
            message = "No se pudo abrir «${m.title}». ¿Sigue el archivo en el móvil?"
            skipOrStop(); return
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
        foreground = false
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        if (active) shutdown()
        super.onDestroy()
    }
}
