package com.adri.lovetoy

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

/** 20 bucles sintetizados con ritmos y melodías distintas, listos para probar el juguete. */
class SoundsActivity : Activity() {

    private class Snd(val file: String, val name: String, val desc: String)

    private val sounds = listOf(
        Snd("s01", "Pulso latino", "98 bpm · bajo y percusión con swing"),
        Snd("s02", "Latido", "64 bpm · pulso lento tipo corazón"),
        Snd("s03", "Ola suave", "72 bpm · colchón y notas largas"),
        Snd("s04", "House 124", "124 bpm · bombo a negras, bajo saltarín"),
        Snd("s05", "Techno oscuro", "132 bpm · duro y repetitivo"),
        Snd("s06", "Dembow", "95 bpm · ritmo de reguetón"),
        Snd("s07", "Trap pesado", "140 bpm · 808 y hi-hats rápidos"),
        Snd("s08", "Lo-fi tarde", "80 bpm · relajado, con swing"),
        Snd("s09", "Synthwave", "110 bpm · arpegios años 80"),
        Snd("s10", "Drum and bass", "172 bpm · rápido y con bajo ondulante"),
        Snd("s11", "Funk", "105 bpm · bajo sincopado"),
        Snd("s12", "Ambient lento", "60 bpm · muy suave, con campanas"),
        Snd("s13", "Disco", "120 bpm · bajo de octavas"),
        Snd("s14", "Tropical", "100 bpm · toms y campanas"),
        Snd("s15", "Dubstep", "140 bpm · golpes lentos y wobble"),
        Snd("s16", "Rock marcha", "118 bpm · caja marcada"),
        Snd("s17", "Trance arpegio", "138 bpm · arpegio continuo"),
        Snd("s18", "Tormenta", "90 bpm · toms graves y tensión"),
        Snd("s19", "Misterio", "78 bpm · oscuro y espaciado"),
        Snd("s20", "Reggae suave", "76 bpm · contratiempos")
    )

    private lateinit var status: TextView
    private val pool = Executors.newSingleThreadExecutor()
    private var pending: Intent? = null
    private val REQ = 31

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
            text = "Sonidos"; setTextColor(Color.WHITE); textSize = 26f; typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "20 bucles de 30 a 60 segundos. Suenan en bucle hasta que los pares. La primera vez que uno se usa se analiza en unos segundos. Los controles de cola y ajustes están en Biblioteca."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; setPadding(0, dp(2), 0, dp(12))
        })
        val all = Ui.button(this, "▶ Todos en bucle").apply {
            setTextColor(Color.parseColor("#1A0907")); setBackgroundColor(Color.parseColor("#FF5A4D"))
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { play(sounds.indices.toList(), 2) }
        }
        root.addView(all, LinearLayout.LayoutParams(-1, dp(54)))
        status = TextView(this).apply {
            setTextColor(Color.parseColor("#F5B25A")); textSize = 13f; setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(status)
        for ((i, s) in sounds.withIndex()) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(Color.parseColor("#1B1C1F"))
                setPadding(dp(12), dp(8), dp(8), dp(8))
            }
            val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            txt.addView(TextView(this).apply { text = "${i + 1}. ${s.name}"; setTextColor(Color.WHITE); textSize = 15f })
            txt.addView(TextView(this).apply { text = s.desc; setTextColor(Color.parseColor("#8E8F95")); textSize = 12f })
            row.addView(txt, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Ui.button(this, "▶").apply { setOnClickListener { play(listOf(i), 1) } },
                LinearLayout.LayoutParams(dp(56), dp(46)))
            root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        root.addView(Ui.button(this, "■ Parar").apply {
            setOnClickListener { startService(Intent(this@SoundsActivity, PlayerService::class.java).setAction("stop")) }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
    }

    /** Prepara (copia y analiza si hace falta) los sonidos y los lanza con el bucle indicado. */
    private fun play(list: List<Int>, loop: Int) {
        if (!Ui.ensure(this, false, REQ)) { pendingPlay = Pair(list, loop); return }
        pool.execute {
            val ids = ArrayList<String>()
            try {
                for ((n, k) in list.withIndex()) {
                    val s = sounds[k]
                    val f = File(filesDir, "sounds_${s.file}.ogg")
                    if (!f.exists()) assets.open("sounds/${s.file}.ogg").use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                    val uri = Uri.fromFile(f)
                    val id = Library.idFor(uri)
                    if (Library.load(this, id) == null) {
                        val m = SongAnalyzer.analyze(this, uri, "Sonido: ${s.name}") { pct ->
                            runOnUiThread { status.text = "Preparando ${s.name} (${n + 1}/${list.size}): $pct %" }
                        }
                        Library.save(this, m)
                    }
                    ids.add(id)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "Error: ${e.message}" }
                return@execute
            }
            runOnUiThread {
                status.text = ""
                PlayerService.loopMode = loop
                PlayerService.message = ""
                startForegroundService(Intent(this, PlayerService::class.java).setAction("playq")
                    .putExtra("ids", ids.toTypedArray()).putExtra("start", 0).putExtra("shuffle", false))
                status.text = "Sonando. Abre Biblioteca para ver la cola y ajustar."
            }
        }
    }

    private var pendingPlay: Pair<List<Int>, Int>? = null

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val p = pendingPlay; pendingPlay = null
        if (requestCode == REQ && p != null) play(p.first, p.second)
    }
}
