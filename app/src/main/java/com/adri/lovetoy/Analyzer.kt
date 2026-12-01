package com.adri.lovetoy

import android.content.SharedPreferences
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow

/** Ajustes compartidos entre las pantallas y el analizador. */
object Cfg {
    @Volatile var mode = 0      // 0 pulso, 1 ola, 2 intenso
    @Volatile var sens = 0.6f
    @Volatile var soft = 0.5f
    @Volatile var cap = 0.8f
    @Volatile var profile = 0   // 0 altavoz del movil, 1 auriculares o altavoz Bluetooth
    @Volatile var advance = 150 // ms que se adelanta la vibracion en el reproductor

    fun defaultAdvance(profile: Int) = if (profile == 0) 150 else 300

    fun load(p: SharedPreferences) {
        mode = p.getInt("mode", 0)
        sens = p.getFloat("sens", 0.6f)
        soft = p.getFloat("soft", 0.5f)
        cap = p.getFloat("cap", 0.8f)
        profile = p.getInt("profile", 0)
        advance = p.getInt("advance$profile", defaultAdvance(profile))
    }

    fun saveAdvance(p: SharedPreferences, v: Int) {
        advance = v
        p.edit().putInt("advance$profile", v).apply()
    }
}

/**
 * Convierte audio en directo en un nivel de vibracion 0..1.
 * Contraste adaptable, deteccion de golpes y suavizado de subida y bajada.
 */
class Analyzer(sr: Int, private val n: Int = 2048) {
    private val fx = FeatureExtractor(sr, n)

    private var lo = 0.3
    private var hi = 0.6
    private var env = 0.0
    private var out = 0.0
    private var t = 0.0
    private var lastBeat = -1.0
    private val fluxHist = ArrayDeque<Double>()

    @Volatile var beat = false
    @Volatile var raw = 0.0

    private fun clamp(x: Double, a: Double = 0.0, b: Double = 1.0) = max(a, minOf(b, x))

    /** x: n muestras en -1..1. dt: segundos entre llamadas. Devuelve nivel 0..1 (ya con el maximo aplicado). */
    fun process(x: FloatArray, dt: Double): Double {
        t += dt
        val sens = Cfg.sens.toDouble()
        val soft = Cfg.soft.toDouble()
        val mode = Cfg.mode
        fx.compute(x)
        val bass = fx.bass
        val mid = fx.mid
        val flux = fx.flux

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
