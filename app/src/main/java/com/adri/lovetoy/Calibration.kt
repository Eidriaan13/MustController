package com.adri.lovetoy

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaRecorder
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Pista de prueba: un pitido cada medio segundo y, a la vez, un pulso de vibracion. */
object Calibration {
    const val ID = "__cal__"
    private const val SR = 44100
    private const val SECS = 20
    const val HOP_MS = 10.0

    private fun file(ctx: Context) = File(ctx.cacheDir, "cal_beep_v1.wav")

    private fun ensureWav(ctx: Context): File {
        val f = file(ctx)
        if (f.exists() && f.length() > 1000) return f
        val n = SR * SECS
        val pcm = ShortArray(n)
        val beat = SR / 2
        val len = (0.08 * SR).toInt()
        val tick = (0.004 * SR).toInt()
        for (b in 0 until SECS * 2) {
            val s0 = b * beat
            for (i in 0 until len) {
                val t = i.toDouble() / SR
                var v = sin(2 * PI * 900 * t) * exp(-t * 28) * 0.8
                if (i < tick) v += sin(2 * PI * 2200 * t) * 0.6 * (1 - i.toDouble() / tick)
                pcm[s0 + i] = (v.coerceIn(-1.0, 1.0) * 32767).toInt().toShort()
            }
        }
        val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + n * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(SR); bb.putInt(SR * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(n * 2)
        for (s in pcm) bb.putShort(s)
        f.writeBytes(bb.array())
        return f
    }

    fun map(ctx: Context): SongMap {
        val f = ensureWav(ctx)
        val empty = ByteArray(0)
        return SongMap(ID, "Prueba de sincronía", Uri.fromFile(f).toString(),
            SECS * 1000L, HOP_MS, empty, empty, empty)
    }

    /** Vibracion de la prueba: nivel maximo 150 ms al inicio de cada pitido. */
    fun steps(): ByteArray {
        val n = (SECS * 1000 / HOP_MS).toInt()
        val out = ByteArray(n)
        for (i in 0 until n) {
            val tMs = (i * HOP_MS).toInt() % 500
            out[i] = if (tMs < 150) 9 else 0
        }
        return out
    }
}

class Snap(val vals: DoubleArray, val cts: LongArray, val map: (Long) -> Long, val precise: Boolean)

/**
 * Mide cuanto tarda el juguete en vibrar desde que se le manda la orden.
 * Manda pulsos fuertes, los oye con el microfono y mide el tiempo hasta que sube el zumbido.
 */
class LatencyMeter(
    private val ctx: Context,
    private val say: (String) -> Unit,
    private val done: (List<Int>, String) -> Unit
) {
    @Volatile private var stopReader = false

    fun start() { Thread { run() }.start() }

    private fun run() {
        val sr = 44100
        val tx = ToyTx(ctx)
        var rec: AudioRecord? = null
        var reader: Thread? = null
        try {
            tx.start()
            var w = 0
            while (!tx.ready && w < 40) { Thread.sleep(50); w++ }
            if (!tx.ready) { done(emptyList(), tx.error ?: "No se pudo emitir por Bluetooth"); return }
            tx.send(Codes.STOP)

            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sr)
                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                .build()
            val r = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(32768)
                .build()
            rec = r

            val lock = Any()
            val values = ArrayList<Double>()
            val centers = ArrayList<Long>()
            var total = 0L
            var tsFrame = 0L
            var tsNano = 0L
            var haveTs = false
            var lastReadNano = 0L
            var lastReadTotal = 0L

            r.startRecording()
            reader = Thread {
                val fx = FeatureExtractor(sr)
                val hop = 256
                val win = FloatArray(2048)
                val buf = ShortArray(hop)
                val ts = AudioTimestamp()
                var chunks = 0
                while (!stopReader) {
                    val n = r.read(buf, 0, hop)
                    if (n <= 0) continue
                    System.arraycopy(win, hop, win, 0, 2048 - hop)
                    for (i in 0 until hop) win[2048 - hop + i] = if (i < n) buf[i] / 32768f else 0f
                    fx.compute(win)
                    val now = System.nanoTime()
                    synchronized(lock) {
                        total += n
                        values.add(fx.bass)
                        centers.add(total - 1024)
                        lastReadNano = now
                        lastReadTotal = total
                        chunks++
                        if (chunks % 20 == 0) {
                            if (r.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                                tsFrame = ts.framePosition; tsNano = ts.nanoTime; haveTs = true
                            }
                        }
                    }
                }
            }
            reader.start()

            say("Escuchando el ambiente…")
            Thread.sleep(1500)
            val sends = ArrayList<Long>()
            val rnd = java.util.Random()
            val trials = 8
            for (k in 1..trials) {
                say("Prueba $k de $trials")
                tx.send(Codes.LADDER[9])
                sends.add(System.nanoTime())
                Thread.sleep(700)
                tx.send(Codes.STOP)
                Thread.sleep(1400L + rnd.nextInt(500))
            }
            Thread.sleep(300)
            stopReader = true
            reader.join(1000)

            val snap = synchronized(lock) {
                val f = tsFrame; val nn = tsNano; val lt = lastReadTotal; val ln = lastReadNano
                val fn: (Long) -> Long = if (haveTs) {
                    { idx -> nn + ((idx - f) * 1_000_000_000L / sr) }
                } else {
                    { idx -> ln - ((lt - idx) * 1_000_000_000L / sr) }
                }
                Snap(values.toDoubleArray(), centers.toLongArray(), fn, haveTs)
            }
            val vals = snap.vals
            val cts = snap.cts
            val mapNano = snap.map
            val precise = snap.precise
            val times = LongArray(cts.size) { mapNano(cts[it]) }

            val lat = ArrayList<Int>()
            for (ts0 in sends) {
                val baseList = ArrayList<Double>()
                var peak = -1.0
                for (i in times.indices) {
                    val dtMs = (times[i] - ts0) / 1_000_000.0
                    if (dtMs >= -450 && dtMs <= -50) baseList.add(vals[i])
                    if (dtMs >= 0 && dtMs <= 650 && vals[i] > peak) peak = vals[i]
                }
                if (baseList.isEmpty() || peak < 0) continue
                baseList.sort()
                val base = baseList[baseList.size / 2]
                if (peak - base < 0.04) continue
                val thr = base + 0.5 * (peak - base)
                for (i in times.indices) {
                    val dtMs = (times[i] - ts0) / 1_000_000.0
                    if (dtMs >= 0 && dtMs <= 650 && vals[i] >= thr) { lat.add(dtMs.toInt()); break }
                }
            }
            done(lat, if (precise) "" else "Aviso: este móvil no da marcas de tiempo exactas del micrófono; el resultado puede variar unos 30 ms.")
        } catch (e: Exception) {
            done(emptyList(), "Error: ${e.message}")
        } finally {
            stopReader = true
            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
            tx.stop()
        }
    }
}
