package com.adri.lovetoy

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Explorador de comandos del juguete (familia Love Spouse).
 * El juguete no se conecta: escucha paquetes de emision BLE con
 * datos de fabricante 0x00FF = 6DB643CE97FE427C + 3 bytes de comando.
 */
class ExplorerActivity : Activity() {

    // cmd, byte1, byte2 (E0..FF), calculados a partir de la captura
    private val cmds = arrayOf(
        intArrayOf(0xE0, 0xB8, 0x2A), intArrayOf(0xE1, 0x31, 0x3B), intArrayOf(0xE2, 0xAA, 0x09), intArrayOf(0xE3, 0x23, 0x18),
        intArrayOf(0xE4, 0x9C, 0x6C), intArrayOf(0xE5, 0x15, 0x7D), intArrayOf(0xE6, 0x8E, 0x4F), intArrayOf(0xE7, 0x07, 0x5E),
        intArrayOf(0xE8, 0xF0, 0xA6), intArrayOf(0xE9, 0x79, 0xB7), intArrayOf(0xEA, 0xE2, 0x85), intArrayOf(0xEB, 0x6B, 0x94),
        intArrayOf(0xEC, 0xD4, 0xE0), intArrayOf(0xED, 0x5D, 0xF1), intArrayOf(0xEE, 0xC6, 0xC3), intArrayOf(0xEF, 0x4F, 0xD2),
        intArrayOf(0xF0, 0x39, 0x3A), intArrayOf(0xF1, 0xB0, 0x2B), intArrayOf(0xF2, 0x2B, 0x19), intArrayOf(0xF3, 0xA2, 0x08),
        intArrayOf(0xF4, 0x1D, 0x7C), intArrayOf(0xF5, 0x94, 0x6D), intArrayOf(0xF6, 0x0F, 0x5F), intArrayOf(0xF7, 0x86, 0x4E),
        intArrayOf(0xF8, 0x71, 0xB6), intArrayOf(0xF9, 0xF8, 0xA7), intArrayOf(0xFA, 0x63, 0x95), intArrayOf(0xFB, 0xEA, 0x84),
        intArrayOf(0xFC, 0x55, 0xF0), intArrayOf(0xFD, 0xDC, 0xE1), intArrayOf(0xFE, 0x47, 0xD3), intArrayOf(0xFF, 0xCE, 0xC2)
    )
    private val STOP = 5 // indice de E5

    private val prefix = intArrayOf(0x6D, 0xB6, 0x43, 0xCE, 0x97, 0xFE, 0x42, 0x7C)
    private val serviceUuid = ParcelUuid.fromString("0000ae8f-0000-1000-8000-00805f9b34fb")

    private var advertiser: BluetoothLeAdvertiser? = null
    private var callback: AdvertiseCallback? = null
    private val handler = Handler(Looper.getMainLooper())

    private val notes = Array(cmds.size) { "" }
    private var current = STOP
    private var auto = false
    private var autoPhaseStop = false
    private var seconds = 4

    private lateinit var title: TextView
    private lateinit var info: TextView
    private lateinit var note: EditText
    private lateinit var autoBtn: Button
    private lateinit var result: TextView
    private val gridButtons = ArrayList<Button>()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#121315")
        buildUi()
        ensurePermission()
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        advertiser = bm.adapter?.bluetoothLeAdvertiser
        if (advertiser == null) info.text = "Activa el Bluetooth y vuelve a abrir la app."
    }

    private fun ensurePermission() {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE), 1)
    }

    private fun hex(i: Int) = "%02X".format(i)

    private fun label(i: Int) = hex(cmds[i][0])

    private fun send(i: Int) {
        val adv = advertiser ?: return
        stopAdv()
        val c = cmds[i]
        val bytes = ByteArray(11)
        for (k in 0 until 8) bytes[k] = prefix[k].toByte()
        bytes[8] = c[0].toByte(); bytes[9] = c[1].toByte(); bytes[10] = c[2].toByte()
        // Los 3 bytes de comando son: c[1], c[2] tras el byte de comando; el paquete real lleva
        // el comando como 3 bytes consecutivos: cmd, b1, b2.
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addManufacturerData(0x00FF, bytes)
            .addServiceUuid(serviceUuid)
            .build()
        val cb = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) {
                runOnUiThread { info.text = "Error al emitir (codigo $errorCode)" }
            }
        }
        callback = cb
        try {
            adv.startAdvertising(settings, data, cb)
        } catch (e: SecurityException) {
            info.text = "Falta el permiso de Bluetooth. Concedelo en Ajustes."
            return
        }
        current = i
        refresh()
    }

    private fun stopAdv() {
        val cb = callback ?: return
        try { advertiser?.stopAdvertising(cb) } catch (_: Exception) {}
        callback = null
    }

    private fun saveNote() {
        notes[current] = note.text.toString().trim()
    }

    private fun refresh() {
        title.text = label(current) + if (current == STOP) "  PARAR" else ""
        info.text = if (callback != null) "Emitiendo ${label(current)}" else "Parado"
        note.setText(notes[current])
        for ((k, b) in gridButtons.withIndex()) {
            val on = k == current && callback != null
            b.setBackgroundColor(Color.parseColor(if (on) "#FF5A4D" else if (notes[k].isNotEmpty()) "#2F4A38" else "#232427"))
            b.setTextColor(if (on) Color.parseColor("#1A0907") else Color.WHITE)
        }
    }

    private fun go(i: Int) {
        saveNote()
        send(i)
    }

    private val autoStep = object : Runnable {
        override fun run() {
            if (!auto) return
            if (!autoPhaseStop) {
                // pasar a la fase de parada breve
                saveNote()
                send(STOP)
                autoPhaseStop = true
                handler.postDelayed(this, 900)
            } else {
                var next = current
                // buscar el siguiente comando valido (se salta E5)
                autoPhaseStop = false
                next = (autoIndex + 1) % cmds.size
                if (next == STOP) next = (next + 1) % cmds.size
                if (next == 0) { stopAuto(); return }
                autoIndex = next
                send(next)
                handler.postDelayed(this, seconds * 1000L)
            }
        }
    }
    private var autoIndex = 0

    private fun startAuto() {
        saveNote()
        auto = true
        autoPhaseStop = false
        autoIndex = 0
        autoBtn.text = "■ Detener recorrido"
        send(0)
        handler.postDelayed(autoStep, seconds * 1000L)
    }

    private fun stopAuto() {
        auto = false
        handler.removeCallbacks(autoStep)
        autoBtn.text = "▶ Recorrer todos solo"
        send(STOP)
    }

    private fun copyResults() {
        saveNote()
        val sb = StringBuilder()
        for (i in cmds.indices) if (notes[i].isNotEmpty()) sb.append(label(i)).append(": ").append(notes[i]).append('\n')
        val txt = if (sb.isEmpty()) "(sin notas)" else sb.toString()
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("resultados", txt))
        result.text = "Copiado. Pegalo en el chat:\n$txt"
    }

    private fun mkButton(text: String, bg: String = "#232427", fg: Int = Color.WHITE): Button =
        Button(this).apply {
            this.text = text
            setTextColor(fg)
            setBackgroundColor(Color.parseColor(bg))
            isAllCaps = false
            textSize = 15f
        }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
            setBackgroundColor(Color.parseColor("#121315"))
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)

        val head = TextView(this).apply {
            text = "Explorador de comandos"
            setTextColor(Color.WHITE); textSize = 22f; typeface = Typeface.DEFAULT_BOLD
        }
        root.addView(head)
        root.addView(TextView(this).apply {
            text = "Pulsa un comando y nota que hace el juguete. O deja que los recorra solo."
            setTextColor(Color.parseColor("#8E8F95")); textSize = 14f
            setPadding(0, dp(4), 0, dp(12))
        })

        title = TextView(this).apply {
            text = "E5  PARAR"; setTextColor(Color.parseColor("#FF5A4D"))
            textSize = 48f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }
        root.addView(title)
        info = TextView(this).apply {
            text = "Parado"; setTextColor(Color.parseColor("#8E8F95")); textSize = 14f; gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        }
        root.addView(info)

        val stopBtn = mkButton("PARAR (E5)", "#FF5A4D", Color.parseColor("#1A0907")).apply {
            setOnClickListener { auto = false; handler.removeCallbacks(autoStep); autoBtn.text = "▶ Recorrer todos solo"; go(STOP) }
        }
        root.addView(stopBtn, LinearLayout.LayoutParams(-1, dp(56)))

        autoBtn = mkButton("▶ Recorrer todos solo").apply {
            setOnClickListener { if (auto) stopAuto() else startAuto() }
        }
        root.addView(autoBtn, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(8) })

        val secRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val secTxt = TextView(this).apply { text = "Segundos por comando: $seconds"; setTextColor(Color.WHITE); textSize = 14f }
        val minus = mkButton("−").apply { setOnClickListener { if (seconds > 2) { seconds--; secTxt.text = "Segundos por comando: $seconds" } } }
        val plus = mkButton("+").apply { setOnClickListener { if (seconds < 15) { seconds++; secTxt.text = "Segundos por comando: $seconds" } } }
        secRow.addView(secTxt, LinearLayout.LayoutParams(0, -2, 1f))
        secRow.addView(minus, LinearLayout.LayoutParams(dp(52), dp(44)))
        secRow.addView(plus, LinearLayout.LayoutParams(dp(52), dp(44)).apply { leftMargin = dp(6) })
        root.addView(secRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        note = EditText(this).apply {
            hint = "Nota del comando actual (ej. pulsos rapidos, fuerte...)"
            setHintTextColor(Color.parseColor("#6B6C72")); setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setBackgroundColor(Color.parseColor("#1B1C1F")); setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        root.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // cuadricula 4 x 8
        var row: LinearLayout? = null
        for (i in cmds.indices) {
            if (i % 4 == 0) {
                row = LinearLayout(this)
                root.addView(row, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(6) })
            }
            val b = mkButton(label(i)).apply {
                typeface = Typeface.MONOSPACE
                setOnClickListener {
                    auto = false; handler.removeCallbacks(autoStep); autoBtn.text = "▶ Recorrer todos solo"
                    go(i)
                }
            }
            gridButtons.add(b)
            row!!.addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(3); rightMargin = dp(3) })
        }

        val copy = mkButton("Copiar mis notas").apply { setOnClickListener { copyResults() } }
        root.addView(copy, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) })
        result = TextView(this).apply { setTextColor(Color.parseColor("#F5B25A")); textSize = 13f; setPadding(0, dp(8), 0, 0) }
        root.addView(result)
        refresh()
    }

    override fun onPause() {
        super.onPause()
        auto = false
        handler.removeCallbacks(autoStep)
        stopAdv()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        advertiser = bm.adapter?.bluetoothLeAdvertiser
    }
}
