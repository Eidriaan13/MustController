package com.adri.lovetoy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Ajustes de sincronia: prueba de pitido + vibracion y medicion automatica del retraso del juguete. */
class CalibrationActivity : Activity() {

    private val REQ_PERMS = 21

    private lateinit var prefs: SharedPreferences
    private lateinit var advHandle: SliderHandle
    private lateinit var testBtn: Button
    private lateinit var measureBtn: Button
    private lateinit var applyBtn: Button
    private lateinit var result: TextView
    private val profBtns = ArrayList<Button>()
    private var pendingMeasure = false
    private var measuring = false
    private var measured = 0
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#121315")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        Cfg.load(prefs)
        buildUi()
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = PlayerService.active && PlayerService.title == "Prueba de sincronía"
            testBtn.text = if (on) "■ Parar la prueba" else "▶ Empezar la prueba"
            testBtn.setBackgroundColor(Color.parseColor(if (on) "#3A3B40" else "#FF5A4D"))
            testBtn.setTextColor(if (on) Color.WHITE else Color.parseColor("#1A0907"))
            handler.postDelayed(this, 200)
        }
    }

    private fun refreshProfiles() {
        for ((i, b) in profBtns.withIndex()) {
            val on = i == Cfg.profile
            b.setBackgroundColor(Color.parseColor(if (on) "#FF5A4D" else "#232427"))
            b.setTextColor(if (on) Color.parseColor("#1A0907") else Color.WHITE)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
            setBackgroundColor(Color.parseColor("#121315"))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(TextView(this).apply {
            text = "Sincronía"; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Ajusta cuánto se adelanta la vibración para que llegue a la vez que el sonido."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; setPadding(0, dp(2), 0, dp(12))
        })

        // perfil
        root.addView(TextView(this).apply {
            text = "¿Por dónde suena la música?"; setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        val row = LinearLayout(this)
        val names = arrayOf("Altavoz del móvil", "Bluetooth / auriculares")
        for (i in 0..1) {
            val b = Ui.button(this, names[i])
            b.setOnClickListener {
                Cfg.profile = i
                prefs.edit().putInt("profile", i).apply()
                Cfg.advance = prefs.getInt("advance$i", Cfg.defaultAdvance(i))
                advHandle.set(Cfg.advance)
                refreshProfiles()
            }
            profBtns.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        root.addView(row)
        root.addView(TextView(this).apply {
            text = "Cada salida de sonido tiene su propio ajuste. Por Bluetooth el sonido llega más tarde, así que necesita más adelanto."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 12f; setPadding(0, dp(6), 0, 0)
        })

        // prueba manual
        root.addView(TextView(this).apply {
            text = "1. Prueba de sonido y vibración"; setTextColor(Color.WHITE); textSize = 17f
            typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(22), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "Oirás un pitido cada medio segundo y el juguete vibrará a la vez. Mueve el deslizador hasta que pitido y vibración coincidan. " +
                    "Si la vibración llega tarde, sube el valor. Si llega antes, bájalo. Se guarda solo."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 13f; setPadding(0, 0, 0, dp(8))
        })
        testBtn = Ui.button(this, "▶ Empezar la prueba").apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { toggleTest() }
        }
        root.addView(testBtn, LinearLayout.LayoutParams(-1, dp(54)))
        advHandle = Ui.slider(this, root, "Adelanto (ms)", Cfg.advance, 0, 600) { Cfg.saveAdvance(prefs, it) }

        // medicion automatica
        root.addView(TextView(this).apply {
            text = "2. Medir el retraso del juguete"; setTextColor(Color.WHITE); textSize = 17f
            typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(26), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "La app manda 8 pulsos y los oye con el micrófono. Pega el juguete a la parte de abajo del móvil, " +
                    "en un sitio sin ruido, y no toques nada durante unos 20 segundos. Mide el retraso del juguete; " +
                    "luego afínalo con la prueba de arriba."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 13f; setPadding(0, 0, 0, dp(8))
        })
        measureBtn = Ui.button(this, "Medir ahora").apply { setOnClickListener { measure() } }
        root.addView(measureBtn, LinearLayout.LayoutParams(-1, dp(52)))
        result = TextView(this).apply {
            setTextColor(Color.parseColor("#F5B25A")); textSize = 14f; setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(result)
        applyBtn = Ui.button(this, "Aplicar").apply {
            visibility = android.view.View.GONE
            setOnClickListener {
                Cfg.saveAdvance(prefs, measured)
                advHandle.set(measured)
                result.text = "Aplicado: adelanto de $measured ms. Afínalo con la prueba de arriba."
                visibility = android.view.View.GONE
            }
        }
        root.addView(applyBtn, LinearLayout.LayoutParams(-1, dp(48)))
        refreshProfiles()
    }

    private fun toggleTest() {
        if (PlayerService.active) {
            startService(Intent(this, PlayerService::class.java).setAction("stop"))
            return
        }
        if (!Ui.ensure(this, false, REQ_PERMS)) { pendingMeasure = false; return }
        startForegroundService(Intent(this, PlayerService::class.java).setAction("playcal"))
    }

    private fun measure() {
        if (measuring) return
        if (!Ui.ensure(this, true, REQ_PERMS)) { pendingMeasure = true; return }
        if (PlayerService.active) startService(Intent(this, PlayerService::class.java).setAction("stop"))
        measuring = true
        measureBtn.isEnabled = false
        applyBtn.visibility = android.view.View.GONE
        result.text = "Preparando…"
        // pequeña espera para que el reproductor suelte el Bluetooth
        handler.postDelayed({
            LatencyMeter(applicationContext,
                { msg -> runOnUiThread { result.text = msg } },
                { lat, note -> runOnUiThread { finish(lat, note) } }
            ).start()
        }, 900)
    }

    private fun finish(lat: List<Int>, note: String) {
        measuring = false
        measureBtn.isEnabled = true
        if (lat.size < 3) {
            result.text = (if (note.isNotEmpty()) "$note\n" else "") +
                    "No he oído bien el juguete (${lat.size} de 8 pulsos). Acércalo más al micrófono y prueba en un sitio más silencioso."
            return
        }
        val s = lat.sorted()
        measured = s[s.size / 2]
        result.text = "Retraso del juguete: $measured ms\n" +
                "(mediana de ${lat.size} pruebas, entre ${s.first()} y ${s.last()} ms)" +
                (if (note.isNotEmpty()) "\n$note" else "")
        applyBtn.text = "Aplicar $measured ms"
        applyBtn.visibility = android.view.View.VISIBLE
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) {
            if (pendingMeasure) { pendingMeasure = false; measure() }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }
}
