package com.adri.lovetoy

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/** Secuencias de vibración sin música. Cada una es un bucle de niveles 0..9 cada 10 ms. */
object Patterns {
    class Pat(val name: String, val desc: String, val lenMs: Int, val f: (Int) -> Double)

    private const val HOP = 10
    private fun lvl(x: Double) = x.roundToInt().coerceIn(0, 9)

    private fun bursts(seed: Long, len: Int, minGap: Int, maxGap: Int, minOn: Int, maxOn: Int, lo: Int, hi: Int): IntArray {
        val r = Random(seed); val a = IntArray(len / HOP); var t = 0
        while (t < len) {
            t += minGap + r.nextInt(maxGap - minGap + 1)
            val on = minOn + r.nextInt(maxOn - minOn + 1); val l = lo + r.nextInt(hi - lo + 1)
            var k = t; while (k < t + on && k / HOP < a.size) { a[k / HOP] = l; k += HOP }
            t += on
        }
        return a
    }
    private val stormA = bursts(7, 30000, 150, 1400, 100, 700, 4, 9)
    private val teaseA = bursts(11, 40000, 300, 2500, 60, 350, 3, 8)

    val all: List<Pat> = listOf(
        Pat("Latido", "Dos golpes y pausa, como un corazón", 20000) { t ->
            val p = t % 1000; if (p < 130 || (p in 250..380)) 8.0 else 0.0 },
        Pat("Ola lenta", "Sube y baja suavemente cada 8 s", 32000) { t ->
            4.5 + 4.5 * sin(2 * PI * t / 8000.0 - PI / 2) },
        Pat("Escalera", "Sube un nivel cada 1,5 s y vuelve a bajar", 30000) { t ->
            val k = (t / 1500) % 18; (if (k <= 9) k else 18 - k).toDouble() },
        Pat("Pulso rápido", "Golpes secos, 3 por segundo", 15000) { t ->
            if (t % 330 < 160) 8.0 else 0.0 },
        Pat("Respiración", "4 s subiendo, pausa, 4 s bajando", 24000) { t ->
            val p = t % 12000
            when { p < 4000 -> 9.0 * p / 4000; p < 6000 -> 9.0; p < 10000 -> 9.0 * (10000 - p) / 4000; else -> 0.0 } },
        Pat("Crescendo", "Del silencio al máximo en 30 s y corte", 34000) { t ->
            if (t < 30000) 9.0 * t / 30000 else 0.0 },
        Pat("Staccato", "Alterna flojo y fuerte cada 250 ms", 16000) { t ->
            if ((t / 250) % 2 == 0) 3.0 else 9.0 },
        Pat("Tic-tac", "Toques muy cortos y suaves, 2 por segundo", 20000) { t ->
            if (t % 500 < 70) 6.0 else 0.0 },
        Pat("Tambor 120", "Compás de 4 con acento en el primer tiempo", 32000) { t ->
            val p = t % 2000; val b = p / 500; val q = p % 500
            if (q < 120) (if (b == 0) 9.0 else 5.0) else 0.0 },
        Pat("Olas dobles", "Dos olas de distinta velocidad mezcladas", 40000) { t ->
            4.5 + 2.6 * sin(2 * PI * t / 5000.0) + 2.2 * sin(2 * PI * t / 1700.0) },
        Pat("Tormenta", "Ráfagas aleatorias de intensidad variable", 30000) { t ->
            stormA[(t / HOP).coerceAtMost(stormA.size - 1)].toDouble() },
        Pat("Provocación", "Toques sueltos e impredecibles, con pausas", 40000) { t ->
            teaseA[(t / HOP).coerceAtMost(teaseA.size - 1)].toDouble() },
        Pat("Montaña rusa", "Subidas lentas y bajadas en picado", 36000) { t ->
            val p = t % 9000
            if (p < 6000) 9.0 * p / 6000 else if (p < 6600) 9.0 else 0.0 },
        Pat("Morse SOS", "Tres cortos, tres largos, tres cortos", 18000) { t ->
            val p = t % 9000; var x = 0; var on = false
            val seq = intArrayOf(200,200,200,200,200,600, 600,200,600,200,600,600, 200,200,200,200,200,1500)
            var k = 0; var acc = 0
            while (k < seq.size) { if (p < acc + seq[k]) { on = (k % 2 == 0); break }; acc += seq[k]; k++ }
            if (on) 9.0 else 0.0 },
        Pat("Pulso creciente", "El ritmo se acelera poco a poco", 30000) { t ->
            val period = (900 - 700.0 * t / 30000).coerceAtLeast(200.0)
            // fase acumulada aproximada
            val ph = (t / period) % 1.0; if (ph < 0.35) 8.0 else 0.0 }
    )

    fun id(k: Int) = "pat:$k"
    fun index(id: String): Int = id.removePrefix("pat:").toIntOrNull() ?: -1

    fun steps(k: Int): ByteArray {
        val p = all[k]; val n = p.lenMs / HOP
        return ByteArray(n) { lvl(p.f(it * HOP)).toByte() }
    }

    private fun silence(ctx: Context, lenMs: Int): File {
        val f = File(ctx.cacheDir, "silence_$lenMs.wav")
        if (f.exists() && f.length() > 100) return f
        val sr = 8000; val n = sr * lenMs / 1000
        val bb = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + n * 2); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(sr); bb.putInt(sr * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(n * 2)
        f.writeBytes(bb.array())
        return f
    }

    fun map(ctx: Context, k: Int): SongMap {
        val p = all[k]; val e = ByteArray(0)
        return SongMap(id(k), p.name, Uri.fromFile(silence(ctx, p.lenMs)).toString(), p.lenMs.toLong(), HOP.toDouble(), e, e, e)
    }
}
