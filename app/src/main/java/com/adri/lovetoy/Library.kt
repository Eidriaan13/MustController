package com.adri.lovetoy

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Mapa de una cancion: tres numeros por bloque de audio. No lleva el audio. */
class SongMap(
    val id: String,
    val title: String,
    val uri: String,
    val durationMs: Long,
    val hopMs: Double,
    val bass: ByteArray,
    val mid: ByteArray,
    val flux: ByteArray
)

object Library {
    private fun dir(ctx: Context): File = File(ctx.filesDir, "songs").also { it.mkdirs() }

    fun save(ctx: Context, m: SongMap) {
        val o = JSONObject()
        o.put("id", m.id); o.put("title", m.title); o.put("uri", m.uri)
        o.put("durationMs", m.durationMs); o.put("hopMs", m.hopMs)
        o.put("bass", Base64.encodeToString(m.bass, Base64.NO_WRAP))
        o.put("mid", Base64.encodeToString(m.mid, Base64.NO_WRAP))
        o.put("flux", Base64.encodeToString(m.flux, Base64.NO_WRAP))
        File(dir(ctx), m.id + ".json").writeText(o.toString())
    }

    private fun read(f: File): SongMap? = try {
        val o = JSONObject(f.readText())
        SongMap(
            o.getString("id"), o.getString("title"), o.getString("uri"),
            o.getLong("durationMs"), o.getDouble("hopMs"),
            Base64.decode(o.getString("bass"), Base64.NO_WRAP),
            Base64.decode(o.getString("mid"), Base64.NO_WRAP),
            Base64.decode(o.getString("flux"), Base64.NO_WRAP)
        )
    } catch (e: Exception) { null }

    fun load(ctx: Context, id: String): SongMap? = read(File(dir(ctx), "$id.json"))

    fun list(ctx: Context): List<SongMap> =
        (dir(ctx).listFiles() ?: emptyArray()).filter { it.name.endsWith(".json") }
            .mapNotNull { read(it) }.sortedBy { it.title.lowercase() }

    fun delete(ctx: Context, id: String) { File(dir(ctx), "$id.json").delete() }

    fun idFor(uri: Uri): String = Integer.toHexString(uri.toString().hashCode())
}

/** Decodifica una cancion entera y saca su mapa. Tarda unos segundos. */
object SongAnalyzer {

    fun analyze(ctx: Context, uri: Uri, title: String, onProgress: (Int) -> Unit): SongMap {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var track = -1
        var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break }
        }
        if (track < 0 || fmt == null) { ex.release(); throw IllegalStateException("No es un archivo de audio") }
        ex.selectTrack(track)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        val durUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()
        val info = MediaCodec.BufferInfo()

        val hop = 1024
        val pend = FloatArray(hop)
        var pn = 0
        val win = FloatArray(2048)
        var fx: FeatureExtractor? = null
        var fxSr = 0
        val bassOut = ByteArrayOutputStream()
        val midOut = ByteArrayOutputStream()
        val fluxOut = ByteArrayOutputStream()

        fun flush() {
            val f = fx ?: return
            System.arraycopy(win, hop, win, 0, hop)
            System.arraycopy(pend, 0, win, hop, hop)
            f.compute(win)
            bassOut.write((f.bass * 255).roundToInt().coerceIn(0, 255))
            midOut.write((f.mid * 255).roundToInt().coerceIn(0, 255))
            fluxOut.write((f.flux * 2000).roundToInt().coerceIn(0, 255))
        }

        var inDone = false
        var outDone = false
        var lastPct = -1
        try {
            while (!outDone) {
                if (!inDone) {
                    val ii = codec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val buf = codec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(buf, 0)
                        if (sz < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inDone = true
                        } else {
                            codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10000)
                if (oi >= 0) {
                    val ob = codec.getOutputBuffer(oi)!!
                    ob.position(info.offset)
                    ob.limit(info.offset + info.size)
                    if (info.size > 0) {
                        if (fx == null || fxSr != sr) { fx = FeatureExtractor(sr); fxSr = sr }
                        val bo = ob.order(ByteOrder.nativeOrder())
                        if (pcmFloat) {
                            val fb = bo.asFloatBuffer()
                            val frames = fb.remaining() / ch
                            for (i in 0 until frames) {
                                var s = 0f
                                for (c in 0 until ch) s += fb.get()
                                pend[pn++] = s / ch
                                if (pn == hop) { pn = 0; flush() }
                            }
                        } else {
                            val sb = bo.asShortBuffer()
                            val frames = sb.remaining() / ch
                            for (i in 0 until frames) {
                                var s = 0
                                for (c in 0 until ch) s += sb.get().toInt()
                                pend[pn++] = s / (32768f * ch)
                                if (pn == hop) { pn = 0; flush() }
                            }
                        }
                    }
                    if (durUs > 0) {
                        val pct = (info.presentationTimeUs * 100 / durUs).toInt().coerceIn(0, 99)
                        if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                } else if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val nf = codec.outputFormat
                    sr = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    pcmFloat = nf.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                            nf.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            try { codec.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }

        val bass = bassOut.toByteArray()
        if (bass.size < 10) throw IllegalStateException("Audio demasiado corto o no legible")
        val hopMs = hop * 1000.0 / (if (fxSr > 0) fxSr else sr)
        onProgress(100)
        return SongMap(Library.idFor(uri), title, uri.toString(), (bass.size * hopMs).toLong(), hopMs,
            bass, midOut.toByteArray(), fluxOut.toByteArray())
    }
}

/** Convierte el mapa en un nivel (0..9) por bloque, con los ajustes actuales. */
object Render {
    private fun cl(x: Double) = max(0.0, min(1.0, x))

    fun steps(m: SongMap): ByteArray {
        val n = m.bass.size
        val out = ByteArray(n)
        if (n == 0) return out
        val dt = m.hopMs / 1000.0
        val sens = Cfg.sens.toDouble()
        val soft = Cfg.soft.toDouble()
        val mode = Cfg.mode
        val cap = Cfg.cap.toDouble()

        val v = DoubleArray(n)
        for (i in 0 until n) {
            val b = (m.bass[i].toInt() and 255) / 255.0
            val md = (m.mid[i].toInt() and 255) / 255.0
            v[i] = if (mode == 2) b * 0.6 + md * 0.4 else b
        }

        // contraste local: minimo y maximo de cada tramo de unos 15 s
        val block = max(1, (5.0 / dt).toInt())
        val halfW = max(block, (7.5 / dt).toInt())
        val nb = (n + block - 1) / block
        val loB = DoubleArray(nb)
        val hiB = DoubleArray(nb)
        for (k in 0 until nb) {
            val c = k * block + block / 2
            val a = max(0, c - halfW)
            val b = min(n, c + halfW)
            val seg = v.copyOfRange(a, b)
            seg.sort()
            loB[k] = seg[(seg.size * 0.05).toInt()]
            hiB[k] = seg[min(seg.size - 1, (seg.size * 0.98).toInt())]
        }

        // flujo acumulado para la media centrada
        val f = DoubleArray(n) { (m.flux[it].toInt() and 255) / 2000.0 }
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + f[i]
        val w = max(1, (0.5 / dt).toInt())

        var env = 0.0
        var o = 0.0
        var lastBeat = -1.0
        for (i in 0 until n) {
            val t = i * dt
            val tt = (i - block / 2.0) / block
            val k0 = floor(tt).toInt().coerceIn(0, nb - 1)
            val k1 = min(nb - 1, k0 + 1)
            val fr = (tt - k0).coerceIn(0.0, 1.0)
            val lo = loB[k0] + (loB[k1] - loB[k0]) * fr
            val hi = hiB[k0] + (hiB[k1] - hiB[k0]) * fr
            val range = max(hi - lo, 0.07)
            val nn = cl((v[i] - lo) / range).pow(1.9 - sens * 1.2)

            val a = max(0, i - w)
            val b = min(n, i + w + 1)
            val avg = (pre[b] - pre[a]) / (b - a)
            val thr = avg * (1.9 - sens * 0.7) + 0.004
            var beat = false
            var strength = 0.0
            if (f[i] > thr && t - lastBeat > 0.17) {
                beat = true; lastBeat = t
                strength = cl((f[i] - thr) / (0.05 + avg * 2) + 0.45)
            }

            var target: Double
            if (mode == 0) {
                if (beat) env = max(env, strength)
                env *= exp(-dt / (0.09 + soft * 0.25))
                target = max(env, nn * 0.22)
            } else if (mode == 1) {
                target = nn
            } else {
                if (beat) env = max(env, strength)
                env *= exp(-dt / (0.07 + soft * 0.15))
                target = cl(nn.pow(0.75) * 0.85 + env * 0.5)
            }
            val bb = (m.bass[i].toInt() and 255)
            val mm = (m.mid[i].toInt() and 255)
            if (bb < 5 && mm < 5) target = 0.0

            val att = if (mode == 2) 0.02 else 0.04
            val rel = 0.06 + soft * 0.5
            val kk = if (target > o) 1 - exp(-dt / att) else 1 - exp(-dt / rel)
            o += (target - o) * kk
            val lvl = cl(o) * cap
            out[i] = Math.round(lvl * 9).toInt().coerceIn(0, 9).toByte()
        }
        return out
    }
}
