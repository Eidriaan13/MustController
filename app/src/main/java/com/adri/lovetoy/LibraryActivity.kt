package com.adri.lovetoy

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.util.concurrent.Executors

/** Biblioteca de canciones: subes tus archivos, la app los analiza y los reproduce con vibracion sincronizada. */
class LibraryActivity : Activity() {

    private val REQ_PICK = 10
    private val REQ_PERMS = 11

    private lateinit var prefs: SharedPreferences
    private lateinit var songsBox: LinearLayout
    private lateinit var progress: TextView
    private lateinit var panel: LinearLayout
    private lateinit var pTitle: TextView
    private lateinit var pTime: TextView
    private lateinit var pLevel: TextView
    private lateinit var pBar: SeekBar
    private lateinit var pPlay: Button
    private lateinit var pMsg: TextView
    private lateinit var chart: LevelView
    private val modeBtns = ArrayList<Button>()
    private var dragging = false
    private var pendingPlay: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fmt(ms: Int): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#121315")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("cfg", Context.MODE_PRIVATE)
        Cfg.load(prefs)
        buildUi()
        renderList()
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val on = PlayerService.active
            panel.visibility = if (on) View.VISIBLE else View.GONE
            if (on) {
                pTitle.text = PlayerService.title
                pTime.text = fmt(PlayerService.posMs) + " / " + fmt(PlayerService.durMs)
                pLevel.text = "Nivel ${PlayerService.step} de 9"
                pPlay.text = if (PlayerService.playing) "⏸" else "▶"
                if (!dragging) { pBar.max = PlayerService.durMs; pBar.progress = PlayerService.posMs }
                chart.push(PlayerService.step / 9f)
            }
            pMsg.text = PlayerService.message
            handler.postDelayed(this, 60)
        }
    }

    private fun mkButton(text: String): Button = Button(this).apply {
        this.text = text; isAllCaps = false; textSize = 15f
        setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#232427"))
    }

    private fun slider(root: LinearLayout, label: String, init: Int, min: Int, top: Int, onChange: (Int) -> Unit) {
        val tv = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(0, dp(10), 0, 0) }
        val sb = SeekBar(this).apply {
            this.max = top - min
            progress = init - min
            progressTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
        }
        fun upd(v: Int) { tv.text = "$label: $v" }
        upd(init)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + min; upd(v); if (fromUser) onChange(v)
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
            text = "Biblioteca"; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Sube tus canciones. La app las analiza una vez y luego vibran clavadas al ritmo."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; setPadding(0, dp(2), 0, dp(12))
        })

        val add = mkButton("＋ Añadir canciones").apply {
            setTextColor(Color.parseColor("#1A0907")); setBackgroundColor(Color.parseColor("#FF5A4D"))
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { pick() }
        }
        root.addView(add, LinearLayout.LayoutParams(-1, dp(54)))
        progress = TextView(this).apply {
            setTextColor(Color.parseColor("#F5B25A")); textSize = 13f; setPadding(0, dp(8), 0, dp(4))
        }
        root.addView(progress)

        // reproductor
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1B1C1F"))
            setPadding(dp(14), dp(14), dp(14), dp(14))
            visibility = View.GONE
        }
        pTitle = TextView(this).apply { setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.DEFAULT_BOLD }
        pTime = TextView(this).apply { setTextColor(Color.parseColor("#8E8F95")); textSize = 13f }
        pLevel = TextView(this).apply { setTextColor(Color.parseColor("#FF5A4D")); textSize = 15f; setPadding(0, dp(4), 0, dp(4)) }
        pBar = SeekBar(this).apply {
            progressTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
            thumbTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(s: SeekBar?) { dragging = true }
                override fun onStopTrackingTouch(s: SeekBar?) {
                    dragging = false
                    startService(Intent(this@LibraryActivity, PlayerService::class.java)
                        .setAction("seek").putExtra("ms", s?.progress ?: 0))
                }
            })
        }
        chart = LevelView(this)
        pMsg = TextView(this).apply { setTextColor(Color.parseColor("#F5B25A")); textSize = 13f; setPadding(0, dp(6), 0, 0) }
        val ctrl = LinearLayout(this)
        pPlay = mkButton("⏸").apply {
            textSize = 20f
            setOnClickListener { startService(Intent(this@LibraryActivity, PlayerService::class.java).setAction("toggle")) }
        }
        val stop = mkButton("■").apply {
            textSize = 20f
            setOnClickListener { startService(Intent(this@LibraryActivity, PlayerService::class.java).setAction("stop")) }
        }
        ctrl.addView(pPlay, LinearLayout.LayoutParams(0, dp(52), 1f).apply { rightMargin = dp(4) })
        ctrl.addView(stop, LinearLayout.LayoutParams(0, dp(52), 1f).apply { leftMargin = dp(4) })

        panel.addView(pTitle); panel.addView(pTime); panel.addView(pLevel)
        panel.addView(chart, LinearLayout.LayoutParams(-1, dp(80)))
        panel.addView(pBar)
        panel.addView(ctrl)
        panel.addView(pMsg)

        // modos y ajustes (se aplican al momento sobre la cancion que suena)
        val modeRow = LinearLayout(this)
        val mn = arrayOf("Pulso", "Ola", "Intenso")
        for (i in 0..2) {
            val b = mkButton(mn[i])
            b.setOnClickListener {
                Cfg.mode = i; prefs.edit().putInt("mode", i).apply(); refreshModes(); PlayerService.refresh()
            }
            modeBtns.add(b)
            modeRow.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }
        panel.addView(TextView(this).apply {
            text = "Modo"; setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(12), 0, dp(4))
        })
        panel.addView(modeRow)
        slider(panel, "Adelanto (ms)", Cfg.advance, 0, 500) { Cfg.advance = it; prefs.edit().putInt("advance", it).apply() }
        slider(panel, "Sensibilidad", (Cfg.sens * 100).toInt(), 0, 100) {
            Cfg.sens = it / 100f; prefs.edit().putFloat("sens", it / 100f).apply(); PlayerService.refresh()
        }
        slider(panel, "Suavidad al bajar", (Cfg.soft * 100).toInt(), 0, 100) {
            Cfg.soft = it / 100f; prefs.edit().putFloat("soft", it / 100f).apply(); PlayerService.refresh()
        }
        slider(panel, "Intensidad máxima", (Cfg.cap * 100).toInt(), 10, 100) {
            Cfg.cap = it / 100f; prefs.edit().putFloat("cap", it / 100f).apply(); PlayerService.refresh()
        }
        root.addView(panel)
        refreshModes()

        root.addView(TextView(this).apply {
            text = "Tus canciones"; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(6))
        })
        songsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(songsBox)
    }

    private fun refreshModes() {
        for ((i, b) in modeBtns.withIndex()) {
            val on = i == Cfg.mode
            b.setBackgroundColor(Color.parseColor(if (on) "#FF5A4D" else "#232427"))
            b.setTextColor(if (on) Color.parseColor("#1A0907") else Color.WHITE)
        }
    }

    private fun renderList() {
        songsBox.removeAllViews()
        val songs = Library.list(this)
        if (songs.isEmpty()) {
            songsBox.addView(TextView(this).apply {
                text = "Todavía no hay canciones. Pulsa «Añadir canciones» y elige archivos de audio de tu móvil."
                setTextColor(Color.parseColor("#8E8F95")); textSize = 14f
            })
            return
        }
        for (s in songs) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#1B1C1F"))
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(TextView(this).apply { text = s.title; setTextColor(Color.WHITE); textSize = 15f; maxLines = 2 })
            txt.addView(TextView(this).apply { text = fmt(s.durationMs.toInt()); setTextColor(Color.parseColor("#8E8F95")); textSize = 12f })
            row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(mkButton("▶").apply { setOnClickListener { play(s.id) } }, LinearLayout.LayoutParams(dp(56), dp(46)))
            row.addView(mkButton("✕").apply {
                setOnClickListener { Library.delete(this@LibraryActivity, s.id); renderList() }
            }, LinearLayout.LayoutParams(dp(56), dp(46)).apply { leftMargin = dp(6) })
            songsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
    }

    private fun needed(): Array<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }

    private fun play(id: String) {
        val missing = needed().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) { pendingPlay = id; requestPermissions(missing.toTypedArray(), REQ_PERMS); return }
        PlayerService.message = ""
        startForegroundService(Intent(this, PlayerService::class.java).setAction("play").putExtra("id", id))
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS) {
            val id = pendingPlay; pendingPlay = null
            if (id != null) play(id)
        }
    }

    private fun pick() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(i, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK || resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        val clip = data.clipData
        if (clip != null) {
            for (k in 0 until clip.itemCount) uris.add(clip.getItemAt(k).uri)
        } else {
            data.data?.let { uris.add(it) }
        }
        for (u in uris) {
            try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        }
        analyzeAll(uris)
    }

    private fun nameOf(u: Uri): String {
        var n: String? = null
        try {
            contentResolver.query(u, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) n = c.getString(i)
            }
        } catch (_: Exception) {}
        val base = n ?: (u.lastPathSegment ?: "Canción")
        return base.substringBeforeLast('.', base)
    }

    private fun analyzeAll(uris: List<Uri>) {
        pool.execute {
            var ok = 0
            val errors = ArrayList<String>()
            for ((idx, u) in uris.withIndex()) {
                val name = nameOf(u)
                try {
                    val m = SongAnalyzer.analyze(this, u, name) { pct ->
                        runOnUiThread { progress.text = "Analizando ${idx + 1}/${uris.size}: $name ($pct %)" }
                    }
                    Library.save(this, m)
                    ok++
                    runOnUiThread { renderList() }
                } catch (e: Exception) {
                    errors.add("$name: ${e.message}")
                }
            }
            runOnUiThread {
                progress.text = if (errors.isEmpty()) "Listo: $ok canciones analizadas."
                else "Listo: $ok analizadas. Fallaron: " + errors.joinToString("; ")
                renderList()
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }
}
