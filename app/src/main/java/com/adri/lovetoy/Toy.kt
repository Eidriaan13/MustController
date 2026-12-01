package com.adri.lovetoy

import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid

/** Comandos del juguete (familia Love Spouse): codigo E0..FF -> 2 bytes que le siguen. */
object Codes {
    private val b1 = intArrayOf(
        0xB8, 0x31, 0xAA, 0x23, 0x9C, 0x15, 0x8E, 0x07, 0xF0, 0x79, 0xE2, 0x6B, 0xD4, 0x5D, 0xC6, 0x4F,
        0x39, 0xB0, 0x2B, 0xA2, 0x1D, 0x94, 0x0F, 0x86, 0x71, 0xF8, 0x63, 0xEA, 0x55, 0xDC, 0x47, 0xCE
    )
    private val b2 = intArrayOf(
        0x2A, 0x3B, 0x09, 0x18, 0x6C, 0x7D, 0x4F, 0x5E, 0xA6, 0xB7, 0x85, 0x94, 0xE0, 0xF1, 0xC3, 0xD2,
        0x3A, 0x2B, 0x19, 0x08, 0x7C, 0x6D, 0x5F, 0x4E, 0xB6, 0xA7, 0x95, 0x84, 0xF0, 0xE1, 0xD3, 0xC2
    )

    const val STOP = 0xE5

    /** Escalera de intensidad: indice 0 = parado, 1..9 = de mas flojo a mas fuerte. */
    val LADDER = intArrayOf(0xE5, 0xF4, 0xF7, 0xF6, 0xF1, 0xF0, 0xF3, 0xF2, 0xFD, 0xFC)

    private val prefix = intArrayOf(0x6D, 0xB6, 0x43, 0xCE, 0x97, 0xFE, 0x42, 0x7C)

    fun payload(code: Int): ByteArray {
        val i = code - 0xE0
        val out = ByteArray(11)
        for (k in 0 until 8) out[k] = prefix[k].toByte()
        out[8] = code.toByte()
        out[9] = b1[i].toByte()
        out[10] = b2[i].toByte()
        return out
    }
}

/** Emite el comando actual como paquete BLE, cambiando los datos sin reiniciar la emision. */
class ToyTx(ctx: Context) {
    private val adv = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager)
        .adapter?.bluetoothLeAdvertiser
    private val uuid = ParcelUuid.fromString("0000ae8f-0000-1000-8000-00805f9b34fb")
    private val handler = Handler(Looper.getMainLooper())
    private var set: AdvertisingSet? = null
    private var callback: AdvertisingSetCallback? = null
    private var wanted = Codes.STOP
    @Volatile var error: String? = null
    @Volatile var ready = false

    private fun data(code: Int): AdvertiseData = AdvertiseData.Builder()
        .setIncludeDeviceName(false)
        .addManufacturerData(0x00FF, Codes.payload(code))
        .addServiceUuid(uuid)
        .build()

    fun start() {
        val a = adv
        if (a == null) { error = "Bluetooth apagado"; return }
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(true)
            .setScannable(true)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        val cb = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(s: AdvertisingSet?, txPower: Int, status: Int) {
                if (status == AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                    set = s
                    error = null
                    ready = true
                    s?.setAdvertisingData(data(wanted))
                } else {
                    error = "Error al emitir ($status)"
                }
            }
        }
        callback = cb
        try {
            a.startAdvertisingSet(params, data(wanted), null, null, null, cb)
        } catch (e: SecurityException) {
            error = "Falta el permiso de Bluetooth"
        }
    }

    fun send(code: Int) {
        wanted = code
        try { set?.setAdvertisingData(data(code)) } catch (_: Exception) {}
    }

    fun stop() {
        send(Codes.STOP)
        val cb = callback ?: return
        handler.postDelayed({
            try { adv?.stopAdvertisingSet(cb) } catch (_: Exception) {}
        }, 600)
        callback = null
    }
}
