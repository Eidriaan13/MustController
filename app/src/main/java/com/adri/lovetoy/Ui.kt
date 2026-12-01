package com.adri.lovetoy

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Build
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** Deslizador con etiqueta; set() lo mueve sin disparar el aviso de cambio. */
class SliderHandle(private val bar: SeekBar, private val tv: TextView, private val label: String, private val lo: Int) {
    fun set(v: Int) { bar.progress = v - lo; tv.text = "$label: $v" }
}

object Ui {
    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun button(ctx: Context, text: String): Button = Button(ctx).apply {
        this.text = text; isAllCaps = false; textSize = 15f
        setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor("#232427"))
    }

    fun slider(ctx: Context, root: LinearLayout, label: String, init: Int, lo: Int, top: Int, onChange: (Int) -> Unit): SliderHandle {
        val tv = TextView(ctx).apply { setTextColor(Color.WHITE); textSize = 14f; setPadding(0, dp(ctx, 10), 0, 0) }
        val sb = SeekBar(ctx)
        sb.max = top - lo
        sb.progress = init - lo
        sb.progressTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
        sb.thumbTintList = ColorStateList.valueOf(Color.parseColor("#FF5A4D"))
        tv.text = "$label: $init"
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                val v = p + lo
                tv.text = "$label: $v"
                if (fromUser) onChange(v)
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        root.addView(tv)
        root.addView(sb)
        return SliderHandle(sb, tv, label, lo)
    }

    /** Permisos que hacen falta para emitir al juguete (y, si se pide, para oir el microfono). */
    fun needed(withMic: Boolean): Array<String> {
        val l = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) l.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        if (withMic) l.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }

    /** Devuelve true si ya estan todos; si no, los pide y devuelve false. */
    fun ensure(act: Activity, withMic: Boolean, req: Int): Boolean {
        val missing = needed(withMic).filter { act.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return true
        act.requestPermissions(missing.toTypedArray(), req)
        return false
    }
}
