package com.adri.lovetoy

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/** Ajustes compartidos entre la pantalla y el analizador. */
object Cfg {
    @Volatile var mode = 0      // 0 pulso, 1 ola, 2 intenso
    @Volatile var sens = 0.6f
    @Volatile var soft = 0.5f
    @Volatile var cap = 0.8f
}

/**
 * Convierte audio en un nivel de vibracion 0..1.
 * Es el mismo algoritmo del Laboratorio de ritmo: energia de graves con contraste
 * adaptable, deteccion de golpes y suavizado de subida y bajada.
 */
class Analyzer(private val sr: Int, private val n: Int = 2048) {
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

    private var lo = 0.3
    private var hi = 0.6
    private var env = 0.0
    private var out = 0.0
    private var t = 0.0
    private var lastBeat = -1.0
    private val fluxHist = ArrayDeque<Double>()

    @Volatile var beat = false
    @Volatile var raw = 0.0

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

    private fun clamp(x: Double, a: Double = 0.0, b: Double = 1.0) = max(a, minOf(b, x))

    /** x: n muestras en -1..1. dt: segundos entre llamadas. Devuelve nivel 0..1 (ya con el maximo aplicado). */
    fun process(x: FloatArray, dt: Double): Double {
        t += dt
        val sens = Cfg.sens.toDouble()
        val soft = Cfg.soft.toDouble()
        val mode = Cfg.mode
        for (i in 0 until n) { re[i] = x[i] * win[i]; im[i] = 0.0 }
        fft()
        for (k in 0 until half) {
            val mag = hypot(re[k], im[k]) / n
            val db = 20 * log10(mag + 1e-12)
            freq[k] = clamp((db + 100) / 70 * 255, 0.0, 255.0).toInt()
        }
        val binHz = sr.toDouble() / n
        val b0 = max(1, (40 / binHz).roundToInt())
        val b1 = max(b0 + 1, (170 / binHz).roundToInt())
        val m1 = (2500 / binHz).roundToInt()
        var bass = 0.0; var mid = 0.0; var flux = 0.0
        for (k in b0..b1) bass += freq[k]
        bass /= (b1 - b0 + 1) * 255.0
        for (k in b1 + 1..m1) mid += freq[k]
        mid /= (m1 - b1) * 255.0
        for (k in 1..b1 + 4) { val d = freq[k] - prev[k]; if (d > 0) flux += d }
        flux /= (b1 + 4) * 255.0
        System.arraycopy(freq, 0, prev, 0, half)

        fluxHist.addLast(flux)
        if (fluxHist.size > 60) fluxHist.removeFirst()
        val avg = fluxHist.sum() / fluxHist.size
        val thr = avg * (1.9 - sens * 0.7) + 0.004
        var isBeat = false
        var strength = 0.0
        if (flux > thr && t - lastBeat > 0.17) {
            isBeat = true; lastBeat = t
            strength = clamp((flux - thr) / (0.05 + avg * 2) + 0.45)
        }
        beat = isBeat

        val v = if (mode == 2) bass * 0.6 + mid * 0.4 else bass
        lo = if (v < lo) v else lo + (v - lo) * dt / 10
        hi = if (v > hi) v else hi + (v - hi) * dt / 5
        val range = max(hi - lo, 0.07)
        var nn = clamp((v - lo) / range)
        nn = nn.pow(1.9 - sens * 1.2)
        raw = nn

        var target: Double
        if (mode == 0) {
            if (isBeat) env = max(env, strength)
            env *= exp(-dt / (0.09 + soft * 0.25))
            target = max(env, nn * 0.22)
        } else if (mode == 1) {
            target = nn
        } else {
            if (isBeat) env = max(env, strength)
            env *= exp(-dt / (0.07 + soft * 0.15))
            target = clamp(nn.pow(0.75) * 0.85 + env * 0.5)
        }
        if (bass < 0.02 && mid < 0.02) target = 0.0

        val att = if (mode == 2) 0.02 else 0.04
        val rel = 0.06 + soft * 0.5
        val k = if (target > out) 1 - exp(-dt / att) else 1 - exp(-dt / rel)
        out += (target - out) * k
        return clamp(out) * Cfg.cap
    }
}
