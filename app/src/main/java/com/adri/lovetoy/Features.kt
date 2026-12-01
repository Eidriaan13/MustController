package com.adri.lovetoy

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Saca de cada bloque de audio tres numeros: energia de graves, energia de medios
 * y "flujo" (cuanto sube la energia respecto al bloque anterior, que es lo que marca un golpe).
 */
class FeatureExtractor(private val sr: Int, private val n: Int = 2048) {
    private val half = n / 2
    private val win = DoubleArray(n) { i ->
        val a = 0.16
        0.5 * (1 - a) - 0.5 * cos(2 * PI * i / (n - 1)) + 0.5 * a * cos(4 * PI * i / (n - 1))
    }
    private val re = DoubleArray(n)
    private val im = DoubleArray(n)
    private val cosT = DoubleArray(half) { cos(2 * PI * it / n) }
    private val sinT = DoubleArray(half) { sin(2 * PI * it / n) }
    private val rev = IntArray(n).also { r ->
        var bits = 0
        while ((1 shl bits) < n) bits++
        for (i in 0 until n) {
            var x = i; var y = 0
            for (b in 0 until bits) { y = (y shl 1) or (x and 1); x = x shr 1 }
            r[i] = y
        }
    }
    private val freq = IntArray(half)
    private val prev = IntArray(half)

    var bass = 0.0
    var mid = 0.0
    var flux = 0.0

    private fun fft() {
        for (i in 0 until n) {
            val j = rev[i]
            if (j > i) {
                val a = re[i]; re[i] = re[j]; re[j] = a
                val b = im[i]; im[i] = im[j]; im[j] = b
            }
        }
        var len = 2
        while (len <= n) {
            val h = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until h) {
                    val wr = cosT[k * step]
                    val wi = -sinT[k * step]
                    val a = i + k
                    val b = a + h
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
                i += len
            }
            len *= 2
        }
    }

    /** x: n muestras en -1..1. Deja el resultado en bass, mid y flux. */
    fun compute(x: FloatArray) {
        for (i in 0 until n) { re[i] = x[i] * win[i]; im[i] = 0.0 }
        fft()
        for (k in 0 until half) {
            val mag = hypot(re[k], im[k]) / n
            val db = 20 * log10(mag + 1e-12)
            freq[k] = ((db + 100) / 70 * 255).coerceIn(0.0, 255.0).toInt()
        }
        val binHz = sr.toDouble() / n
        val b0 = max(1, (40 / binHz).roundToInt())
        val b1 = max(b0 + 1, (170 / binHz).roundToInt())
        val m1 = (2500 / binHz).roundToInt()
        var b = 0.0; var m = 0.0; var f = 0.0
        for (k in b0..b1) b += freq[k]
        b /= (b1 - b0 + 1) * 255.0
        for (k in b1 + 1..m1) m += freq[k]
        m /= (m1 - b1) * 255.0
        for (k in 1..b1 + 4) { val d = freq[k] - prev[k]; if (d > 0) f += d }
        f /= (b1 + 4) * 255.0
        System.arraycopy(freq, 0, prev, 0, half)
        bass = b; mid = m; flux = f
    }
}
