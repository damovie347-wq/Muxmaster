package com.example.muxmaster.cast

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import java.util.concurrent.Executors

/** Telefonu Bluetooth HID faresi yapar (Android 9+). Çağıran önce Bluetooth iznini almalıdır. */
@SuppressLint("MissingPermission", "NewApi")
class HidMouse(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("hid_mouse", Context.MODE_PRIVATE)
    private val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val io = Executors.newSingleThreadExecutor()

    private var hid: BluetoothHidDevice? = null

    @Volatile
    private var host: BluetoothDevice? = null

    /** (bağlı cihaz adı ya da null, durum metni) */
    @Volatile
    var onState: ((String?, String) -> Unit)? = null

    @Volatile
    private var lastStatus = "Hazırlanıyor…"
    private var starting = false

    private val lock = Any()
    private var accX = 0f
    private var accY = 0f
    private var accWheel = 0f
    private var flushing = false

    @Volatile
    private var buttons = 0

    fun devices(): List<BluetoothDevice> =
        runCatching { adapter?.bondedDevices?.sortedBy { it.name.orEmpty() } }.getOrNull().orEmpty()

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            report("Fare modu Android 9 ve üstünde çalışır")
            return
        }
        val bt = adapter
        if (bt == null || !bt.isEnabled) {
            report("Bluetooth'u açıp tekrar deneyin")
            return
        }
        if (hid != null || starting) {
            report(lastStatus)
            return
        }
        starting = true
        report("Hazırlanıyor…")
        val ok = bt.getProfileProxy(app, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                val device = proxy as BluetoothHidDevice
                hid = device
                starting = false
                register(device)
            }

            override fun onServiceDisconnected(profile: Int) {
                hid = null
                host = null
                report("Bluetooth bağlantısı kesildi")
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) starting = false
        if (!ok) report("Bu cihaz Bluetooth fare modunu desteklemiyor")
    }

    private fun register(device: BluetoothHidDevice) {
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "MuxMaster Mouse", "MuxMaster", "MuxMaster",
            BluetoothHidDevice.SUBCLASS1_MOUSE, DESCRIPTOR
        )
        // Düşük gecikme için 11,25 ms
        val qos = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT, 800, 9, 0, 11250,
            BluetoothHidDeviceAppQosSettings.MAX
        )
        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                if (!registered) {
                    host = null
                    report("Fare kapandı. Başka fare uygulaması açıksa kapatın")
                    return
                }
                report("TV'nizi seçin")
                val last = prefs.getString("last", null)
                (pluggedDevice ?: devices().firstOrNull { it.address == last })?.let { connect(it) }
            }

            override fun onConnectionStateChanged(remote: BluetoothDevice, state: Int) {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        host = remote
                        prefs.edit().putString("last", remote.address).apply()
                        report("Bağlı")
                    }
                    BluetoothProfile.STATE_CONNECTING -> report("Bağlanıyor…")
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        host = null
                        report("Bağlı değil")
                    }
                }
            }
        }
        if (!device.registerApp(sdp, null, qos, io, callback)) {
            report("Fare kaydedilemedi. Başka fare uygulamasını kapatın")
        }
    }

    fun connect(device: BluetoothDevice) {
        val proxy = hid
        if (proxy == null) {
            report("Fare henüz hazır değil, birkaç saniye sonra tekrar deneyin")
            start()
            return
        }
        report("Bağlanıyor…")
        if (!proxy.connect(device)) report("Bağlanılamadı. TV'de eşleştirmeyi silip yeniden eşleştirin")
    }

    fun move(dx: Float, dy: Float, wheel: Float = 0f) {
        synchronized(lock) {
            accX += dx
            accY += dy
            accWheel += wheel
            if (flushing || io.isShutdown) return
            flushing = true
            io.execute { flush() }
        }
    }

    /** Biriken hareketi tek raporda yollar; kuyruk oluşmadığı için imleç geride kalmaz. */
    private fun flush() {
        while (true) {
            val x: Int
            val y: Int
            val w: Int
            synchronized(lock) {
                x = accX.toInt().coerceIn(-127, 127)
                y = accY.toInt().coerceIn(-127, 127)
                w = accWheel.toInt().coerceIn(-127, 127)
                accX -= x
                accY -= y
                accWheel -= w
                if (x == 0 && y == 0 && w == 0) {
                    flushing = false
                    return
                }
            }
            send(x, y, w)
            Thread.sleep(8)
        }
    }

    private fun send(x: Int, y: Int, wheel: Int) {
        val target = host ?: return
        runCatching {
            hid?.sendReport(target, 0, byteArrayOf(buttons.toByte(), x.toByte(), y.toByte(), wheel.toByte()))
        }
    }

    /** [button]: 1 sol, 2 sağ. */
    fun button(button: Int, down: Boolean) {
        if (io.isShutdown) return
        io.execute {
            buttons = if (down) buttons or button else buttons and button.inv()
            send(0, 0, 0)
        }
    }

    fun click(button: Int) {
        button(button, true)
        if (!io.isShutdown) io.execute { Thread.sleep(20) }
        button(button, false)
    }

    private fun report(status: String) {
        lastStatus = status
        CastDiagLogger.log("MOUSE", status)
        val name = host?.let { runCatching { it.name }.getOrNull() ?: it.address }
        onState?.invoke(name, status)
    }

    fun close() {
        onState = null
        val device = hid
        if (device != null) {
            runCatching { host?.let { device.disconnect(it) } }
            runCatching { device.unregisterApp() }
            runCatching { adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, device) }
        }
        hid = null
        host = null
        io.shutdown()
    }

    private companion object {
        // 3 tuş + X, Y, tekerlek (standart HID fare tanımı)
        val DESCRIPTOR = intArrayOf(
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x03, 0x15, 0x00, 0x25, 0x01,
            0x95, 0x03, 0x75, 0x01, 0x81, 0x02, 0x95, 0x01, 0x75, 0x05, 0x81, 0x03,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F,
            0x75, 0x08, 0x95, 0x03, 0x81, 0x06, 0xC0, 0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
