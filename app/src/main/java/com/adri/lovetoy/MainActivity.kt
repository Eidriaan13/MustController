package com.adri.lovetoy

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private val REQ_PERMS = 1
    private val REQ_CAPTURE = 2

    private lateinit var prefs: SharedPreferences
    private lateinit var startBtn: Button
    private lateinit var status: TextView
    private lateinit var info: TextView
    private lateinit var chart: LevelView
    private val modeBtns = ArrayList<Button>()
    private val srcBtns = ArrayList<Button>()
    private var useMic = false
    private val handler = Handler(Looper.getMainLooper())

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun bg(on: Boolean) = Color.parseColor(if (on) "#FF5A4D" else "#232427")
    private fun fg(on: Boolean) = if (on) Color.parseColor("#1A0907") else Color.WHITE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#121315")
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        Cfg.mode = prefs.getInt("mode", 0)
        Cfg.sens = prefs.getFloat("sens", 0.6f)
        Cfg.soft = prefs.getFloat("soft", 0.5f)
        Cfg.cap = prefs.getFloat("cap", 0.8f)
        useMic = prefs.getBoolean("mic", false)
        buildUi()
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            chart.push(CaptureService.level)
            val on = CaptureService.running
            startBtn.text = if (on) "■ Parar" else "▶ Empezar"
            startBtn.setBackgroundColor(if (on) Color.parseColor("#3A3B40") else Color.parseColor("#FF5A4D"))
            startBtn.setTextColor(if (on) Color.WHITE else Color.parseColor("#1A0907"))
            info.text = if (on) "Nivel ${CaptureService.step} de 9" + (if (CaptureService.beat) "  ·  golpe" else "") else "Parado"
            status.text = CaptureService.message
            handler.postDelayed(this, 50)
        }
    }

    private fun needed(): Array<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        l.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }

    private fun toggle() {
        if (CaptureService.running) {
            startService(Intent(this, CaptureService::class.java).setAction("stop"))
            return
        }
        val missing = needed().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) { requestPermissions(missing.toTypedArray(), REQ_PERMS); return }
        begin()
    }

    private fun begin() {
        if (useMic) {
            startForegroundService(Intent(this, CaptureService::class.java).putExtra("mic", true))
        } else {
            val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            startActivityForResult(mgr.createScreenCaptureIntent(), REQ_CAPTURE)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) {
            val ok = needed().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED ||
                    it == Manifest.permission.POST_NOTIFICATIONS }
            if (ok) begin() else CaptureService.message = "Faltan permisos. Concédelos en Ajustes."
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE) {
            if (resultCode == RESULT_OK && data != null) {
                startForegroundService(
                    Intent(this, CaptureService::class.java).putExtra("code", resultCode).putExtra("data", data)
                )
            } else {
                CaptureService.message = "Captura cancelada"
            }
        }
    }

    private fun mkButton(text: String): Button = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 15f
        setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#232427"))
    }

    private fun slider(root: LinearLayout, label: String, init: Int, min: Int, onChange: (Int) -> Unit) {
        val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(0, dp(12), 0, 0) }
        val sb = SeekBar(this).apply {
            max = 100 - min
            progress = init - min
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
        }
        fun upd(v: Int) { tv.text = "$label: $v" }
        upd(init)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + min; upd(v); onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(tv)
        root.addView(sb)
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
            setBackgroundColor(Color.parseColor("#121315"))
        }
        setContentView(ScrollView(this).apply { addView(root) })

        root.addView(TextView(this).apply {
            text = "LoveToy"; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Pon música y el juguete sigue el ritmo."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; setPadding(0, dp(2), 0, dp(14))
        })

        // fuente
        val srcRow = LinearLayout(this)
        val names = arrayOf("Audio del móvil", "Micrófono")
        for (i in 0..1) {
            val b = mkButton(names[i])
            b.setOnClickListener {
                if (CaptureService.running) return@setOnClickListener
                useMic = i == 1
                prefs.edit().putBoolean("mic", useMic).apply()
                refreshButtons()
            }
            srcBtns.add(b)
            srcRow.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        root.addView(srcRow)

        startBtn = mkButton("▶ Empezar").apply { textSize = 18f; typeface = Typeface.DEFAULT_BOLD }
        startBtn.setOnClickListener { toggle() }
        root.addView(startBtn, LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(10) })

        info = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER; setPadding(0, dp(14), 0, dp(6))
            typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(info)
        chart = LevelView(this)
        root.addView(chart, LinearLayout.LayoutParams(-1, dp(120)))
        status = TextView(this).apply {
            setTextColor(Color.parseColor("#F5B25A")); textSize = 13f; setPadding(0, dp(8), 0, 0)
        }
        root.addView(status)

        // modos
        root.addView(TextView(this).apply {
            text = "Modo"; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(6))
        })
        val modeRow = LinearLayout(this)
        val mn = arrayOf("Pulso", "Ola", "Intenso")
        for (i in 0..2) {
            val b = mkButton(mn[i])
            b.setOnClickListener {
                Cfg.mode = i; prefs.edit().putInt("mode", i).apply(); refreshButtons()
            }
            modeBtns.add(b)
            modeRow.addView(b, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        root.addView(modeRow)
        root.addView(TextView(this).apply {
            text = "Pulso sigue el golpe, Ola sigue los graves, Intenso es más agresivo."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 12f; setPadding(0, dp(6), 0, 0)
        })

        slider(root, "Sensibilidad", (Cfg.sens * 100).toInt(), 0) { Cfg.sens = it / 100f; prefs.edit().putFloat("sens", it / 100f).apply() }
        slider(root, "Suavidad al bajar", (Cfg.soft * 100).toInt(), 0) { Cfg.soft = it / 100f; prefs.edit().putFloat("soft", it / 100f).apply() }
        slider(root, "Intensidad máxima", (Cfg.cap * 100).toInt(), 10) { Cfg.cap = it / 100f; prefs.edit().putFloat("cap", it / 100f).apply() }

        val lib = mkButton("Biblioteca de canciones").apply {
            setTextColor(Color.parseColor("#1A0907")); setBackgroundColor(Color.parseColor("#F5B25A"))
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { startActivity(Intent(this@MainActivity, LibraryActivity::class.java)) }
        }
        root.addView(lib, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(24) })
        val vib = mkButton("Vibraciones sin sonido").apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, PatternsActivity::class.java)) }
        }
        root.addView(vib, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        val snd = mkButton("Sonidos (20 bucles)").apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, SoundsActivity::class.java)) }
        }
        root.addView(snd, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        val cal = mkButton("Ajustes y latencia").apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, CalibrationActivity::class.java)) }
        }
        root.addView(cal, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) })
        val ex = mkButton("Explorador de comandos").apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, ExplorerActivity::class.java)) }
        }
        root.addView(ex, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        refreshButtons()
    }

    private fun refreshButtons() {
        for ((i, b) in modeBtns.withIndex()) { b.setBackgroundColor(bg(i == Cfg.mode)); b.setTextColor(fg(i == Cfg.mode)) }
        for ((i, b) in srcBtns.withIndex()) { val on = (i == 1) == useMic; b.setBackgroundColor(bg(on)); b.setTextColor(fg(on)) }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }
}

/** Grafica sencilla con los ultimos segundos de nivel. */
class LevelView(ctx: Context) : View(ctx) {
    private val hist = FloatArray(160)
    private var head = 0
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF5A4D") }
    private val bgPaint = Paint().apply { color = Color.parseColor("#0E0F10") }
    private val grid = Paint().apply { color = Color.parseColor("#26282B"); strokeWidth = 2f }

    fun push(v: Float) {
        hist[head] = v
        head = (head + 1) % hist.size
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawRect(0f, 0f, w, h, bgPaint)
        for (i in 1..3) c.drawLine(0f, h * i / 4, w, h * i / 4, grid)
        val bw = w / hist.size
        for (i in hist.indices) {
            val v = hist[(head + i) % hist.size].coerceIn(0f, 1f)
            val bh = v * (h - 6f)
            c.drawRect(RectF(i * bw + 1f, h - bh - 2f, (i + 1) * bw - 1f, h - 2f), fill)
        }
    }
}
