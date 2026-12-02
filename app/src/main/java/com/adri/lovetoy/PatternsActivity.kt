package com.adri.lovetoy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Secuencias de vibración sin sonido, en bucle. */
class PatternsActivity : Activity() {
    private val REQ = 41
    private var pendingK = -1
    private lateinit var now: TextView
    private lateinit var chart: LevelView
    private val handler = Handler(Looper.getMainLooper())
    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#121315")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Cfg.load(getSharedPreferences("cfg", Context.MODE_PRIVATE))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
            setBackgroundColor(Color.parseColor("#121315"))
        }
        setContentView(ScrollView(this).apply { addView(root) })
        root.addView(TextView(this).apply {
            text = "Vibraciones"; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Secuencias sin sonido, en bucle hasta que pares. Funcionan con la pantalla apagada."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; setPadding(0, dp(2), 0, dp(12))
        })
        now = TextView(this).apply { setTextColor(Color.parseColor("#FF5A4D")); textSize = 15f; typeface = Typeface.DEFAULT_BOLD }
        chart = LevelView(this)
        root.addView(now)
        root.addView(chart, LinearLayout.LayoutParams(-1, dp(80)))
        root.addView(Ui.button(this, "■ Parar").apply {
            setOnClickListener { startService(Intent(this@PatternsActivity, PlayerService::class.java).setAction("stop")) }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8); bottomMargin = dp(12) })
        for ((k, p) in Patterns.all.withIndex()) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#1B1C1F"))
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(TextView(this).apply { text = "${k + 1}. ${p.name}"; setTextColor(Color.WHITE); textSize = 15f })
            txt.addView(TextView(this).apply { text = p.desc; setTextColor(Color.parseColor("#8E8F95")); textSize = 12f })
            row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.button(this, "▶").apply { setOnClickListener { play(k) } }, LinearLayout.LayoutParams(dp(56), dp(46)))
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (PlayerService.active) {
                now.text = "${PlayerService.title} · nivel ${PlayerService.step} de 9"
                chart.push(PlayerService.step / 9f)
            } else now.text = "Parado"
            handler.postDelayed(this, 60)
        }
    }

    private fun play(k: Int) {
        if (!Ui.ensure(this, false, REQ)) { pendingK = k; return }
        PlayerService.message = ""
        startForegroundService(Intent(this, PlayerService::class.java).setAction("playq")
            .putExtra("ids", arrayOf(Patterns.id(k))).putExtra("start", 0).putExtra("shuffle", false))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val k = pendingK; pendingK = -1
        if (requestCode == REQ && k >= 0) play(k)
    }

    override fun onDestroy() { handler.removeCallbacks(tick); super.onDestroy() }
}
