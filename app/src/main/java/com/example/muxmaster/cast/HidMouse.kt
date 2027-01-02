package com.example.muxmaster.cast

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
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
    // Geri bildirimler ve fare raporları ayrı iş parçacıklarında çalışır; sürükleme sırasında
    // onSetProtocol / onGetReport / onConnectionStateChanged asla bloklanmaz.
    private val callbackExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hid-mouse-cb").apply { isDaemon = true }
    }
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "hid-mouse-io").apply { isDaemon = true }
    }

    @Volatile
    private var hid: BluetoothHidDevice? = null

    @Volatile
    private var host: BluetoothDevice? = null

    @Volatile
    private var pendingDevice: BluetoothDevice? = null

    @Volatile
    private var isRegistered = false

    @Volatile
    private var registering = false

    @Volatile
    private var autoRetryUsed = false

    @Volatile
    private var protocol: Byte = BluetoothHidDevice.PROTOCOL_REPORT_MODE

    @Volatile
    private var lastFailNotifyMs = 0L

    @Volatile
    private var lastErrorText: String? = null

    /** (bağlı cihaz adı ya da null, durum metni) */
    @Volatile
    var onState: ((String?, String) -> Unit)? = null

    @Volatile
    private var lastStatus = "Hazırlanıyor…"

    @Volatile
    private var starting = false

    private val lock = Any()
    private var accX = 0f
    private var accY = 0f
    private var accWheel = 0f
    private var flushing = false

    @Volatile
    private var buttons = 0

    @Volatile
    private var lastButtonDownMs = 0L

    fun isConnected(): Boolean = host != null && hid != null

    fun notifyDisconnected() {
        val now = System.currentTimeMillis()
        if (now - lastFailNotifyMs > 800L) {
            lastFailNotifyMs = now
            lastErrorText = "Bağlı cihaz yok. Üstten TV'nizi seçin."
            report(lastErrorText!!)
        }
    }

    private fun isLikelyTvOrHost(device: BluetoothDevice): Boolean {
        val name = runCatching { device.name.orEmpty().lowercase() }.getOrDefault("")
        val keywords = listOf("tv", "box", "stick", "chromecast", "shield", "fire", "mi ", "android", "sony", "samsung", "lg", "philips", "tcl", "vestel", "beko", "arcelik", "arçelik", "grundig", "next")
        if (keywords.any { name.contains(it) }) return true
        val major = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()
        return major == android.bluetooth.BluetoothClass.Device.Major.COMPUTER
    }

    fun devices(): List<BluetoothDevice> =
        runCatching {
            adapter?.bondedDevices
                ?.sortedWith(
                    compareByDescending<BluetoothDevice> { isLikelyTvOrHost(it) }
                        .thenBy { it.name.orEmpty().lowercase() }
                )
        }.getOrNull().orEmpty()

    /** Mevcut bağlantı durumunu anında UI'a bildirir (kumanda ↔ fare geçişinde). */
    fun emitCurrentState() {
        val name = host?.let { runCatching { it.name }.getOrNull() ?: it.address }
        val text = when {
            lastErrorText != null -> lastErrorText!!
            name != null -> "Bağlı"
            else -> lastStatus
        }
        onState?.invoke(name, text)
    }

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
        val existing = hid
        if (existing != null) {
            // Zaten bağlıysa bağlantıyı asla kesme, sadece durumu bildir.
            if (host != null) {
                emitCurrentState()
                return
            }
            // Eğer başka bir fare uygulaması yüzünden daha önce kayıt düştüyse yeniden dene.
            if (!isRegistered && !registering) {
                autoRetryUsed = false
                register(existing)
                return
            }
            // Kayıtlı ama henüz bağlı cihaz yoksa sistemde zaten bağlı olanı devral.
            val connected = runCatching { existing.connectedDevices.firstOrNull() }.getOrNull()
            if (connected != null) {
                onHostConnected(connected)
                return
            }
            emitCurrentState()
            return
        }
        if (starting) {
            emitCurrentState()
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
                isRegistered = false
                registering = false
                lastErrorText = null
                report("Bluetooth bağlantısı kesildi")
            }
        }, BluetoothProfile.HID_DEVICE)
        if (!ok) {
            starting = false
            report("Bu cihaz Bluetooth fare modunu desteklemiyor")
        }
    }

    private fun onHostConnected(remote: BluetoothDevice) {
        host = remote
        protocol = BluetoothHidDevice.PROTOCOL_REPORT_MODE
        lastErrorText = null
        prefs.edit().putString("last", remote.address).apply()
        report("Bağlı")
        // Bazı Android TV HID yığınlarını uyandırmak için küçük bir sıfır hareket raporu yolla
        if (!sendExecutor.isShutdown) {
            sendExecutor.execute {
                try {
                    Thread.sleep(150)
                } catch (_: InterruptedException) {
                    return@execute
                }
                sendRaw(0, 0, 0, silentOnFail = true)
            }
        }
    }

    private fun register(device: BluetoothHidDevice) {
        if (registering) return
        registering = true
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "MuxMaster Mouse",
            "MuxMaster HID Mouse",
            "MuxMaster",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            DESCRIPTOR
        )
        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                registering = false
                isRegistered = registered
                if (!registered) {
                    host = null
                    lastErrorText = null
                    if (!autoRetryUsed && !sendExecutor.isShutdown) {
                        autoRetryUsed = true
                        report("Bağlanıyor…")
                        sendExecutor.execute {
                            try {
                                Thread.sleep(600)
                            } catch (_: InterruptedException) {
                                return@execute
                            }
                            if (!isRegistered && !registering && onState != null) {
                                register(device)
                            }
                        }
                        return
                    }
                    report("Fare kapandı. Başka fare uygulaması açıksa kapatıp TV'ye tekrar dokunun")
                    return
                }
                autoRetryUsed = false
                val alreadyConnected = runCatching { device.connectedDevices.firstOrNull() }.getOrNull()
                if (alreadyConnected != null) {
                    pendingDevice = null
                    onHostConnected(alreadyConnected)
                    return
                }
                val target = pendingDevice
                    ?: pluggedDevice
                    ?: prefs.getString("last", null)?.let { addr -> devices().firstOrNull { it.address == addr } }
                pendingDevice = null
                if (target != null) {
                    connectNow(device, target)
                } else {
                    report("TV'nizi seçin")
                }
            }

            override fun onConnectionStateChanged(remote: BluetoothDevice, state: Int) {
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> onHostConnected(remote)
                    BluetoothProfile.STATE_CONNECTING -> {
                        lastErrorText = null
                        report("Bağlanıyor…")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (host?.address == remote.address) host = null
                        lastErrorText = null
                        report("Bağlı değil")
                    }
                }
            }

            override fun onSetProtocol(remote: BluetoothDevice, protocol: Byte) {
                this@HidMouse.protocol = protocol
                CastDiagLogger.log("MOUSE", "Protokol ayarlandı: $protocol")
            }

            override fun onGetReport(remote: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
                val replyId = if (id.toInt() != 0) id.toInt() else MOUSE_REPORT_ID
                val data = if (replyId == MOUSE_REPORT_ID) {
                    byteArrayOf(buttons.toByte(), 0, 0, 0, 0)
                } else {
                    ByteArray(7)
                }
                runCatching {
                    device.replyReport(remote, type, replyId.toByte(), data)
                }
            }

            override fun onVirtualCableUnplug(remote: BluetoothDevice) {
                if (host?.address == remote.address) host = null
                lastErrorText = null
                report("Bağlı değil")
            }
        }
        val ok = runCatching {
            device.registerApp(sdp, null, null, callbackExecutor, callback)
        }.getOrDefault(false)
        if (!ok) {
            registering = false
            isRegistered = false
            if (!autoRetryUsed && !sendExecutor.isShutdown) {
                autoRetryUsed = true
                report("Bağlanıyor…")
                sendExecutor.execute {
                    try {
                        Thread.sleep(450)
                    } catch (_: InterruptedException) {
                        return@execute
                    }
                    if (!isRegistered && !registering && hid === device) {
                        register(device)
                    }
                }
                return
            }
            report("Fare kaydedilemedi. Başka fare uygulamasını kapatıp tekrar deneyin")
        }
    }

    private fun connectNow(proxy: BluetoothHidDevice, device: BluetoothDevice) {
        lastErrorText = null
        report("Bağlanıyor…")
        if (!runCatching { proxy.connect(device) }.getOrDefault(false)) {
            report("Bağlanılamadı. Başka fare uygulaması açıksa kapatıp tekrar deneyin")
        }
    }

    fun connect(device: BluetoothDevice) {
        val proxy = hid
        if (proxy == null) {
            pendingDevice = device
            report("Fare hazırlanıyor…")
            start()
            return
        }
        if (!isRegistered) {
            // Uygulama henüz HID olarak kaydedilmemişse önce kaydet, onaylanınca otomatik bağlan.
            pendingDevice = device
            report("Bağlanıyor…")
            register(proxy)
            return
        }
        val current = host
        if (current?.address == device.address) {
            emitCurrentState()
            return
        }
        if (current != null) {
            runCatching { proxy.disconnect(current) }
            host = null
            if (!sendExecutor.isShutdown) {
                report("Bağlanıyor…")
                sendExecutor.execute {
                    try {
                        Thread.sleep(200)
                    } catch (_: InterruptedException) {
                        return@execute
                    }
                    connectNow(proxy, device)
                }
                return
            }
        }
        connectNow(proxy, device)
    }

    fun move(dx: Float, dy: Float, wheel: Float = 0f) {
        synchronized(lock) {
            accX += dx
            accY += dy
            accWheel += wheel
            if (flushing || sendExecutor.isShutdown) return
            flushing = true
            sendExecutor.execute { flush() }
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
            sendRaw(x, y, w, silentOnFail = false)
            try {
                Thread.sleep(10)
            } catch (_: InterruptedException) {
                synchronized(lock) { flushing = false }
                return
            }
        }
    }

    private fun sendRaw(x: Int, y: Int, wheel: Int, silentOnFail: Boolean) {
        val target = host
        val proxy = hid
        if (target == null || proxy == null) {
            if (!silentOnFail) notifyDisconnected()
            return
        }

        // Referans "Bluetooth Klavye & Fare 6.26.5" uygulaması ile birebir aynı format:
        // Report ID = 2, 5 bayt: [buttons(5 bit + 3 pad), x, y, wheel, hWheel(AC Pan)]
        val data = if (protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE) {
            byteArrayOf(buttons.toByte(), x.toByte(), y.toByte())
        } else {
            byteArrayOf(buttons.toByte(), x.toByte(), y.toByte(), wheel.toByte(), 0)
        }
        val reportId = if (protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE) 0 else MOUSE_REPORT_ID
        val ok = runCatching { proxy.sendReport(target, reportId, data) }.getOrDefault(false)
        if (ok) {
            if (lastErrorText != null) {
                lastErrorText = null
                report("Bağlı")
            }
            return
        }

        if (!silentOnFail) {
            val now = System.currentTimeMillis()
            if (now - lastFailNotifyMs > 1500L) {
                lastFailNotifyMs = now
                val msg = "HID raporu reddedildi (id=$reportId, proto=$protocol). TV'de eşleştirmeyi silip yeniden eşleştirin"
                lastErrorText = msg
                report(msg)
            }
        }
    }

    /** [button]: 1 sol, 2 sağ. */
    fun button(button: Int, down: Boolean) {
        if (sendExecutor.isShutdown) return
        sendExecutor.execute {
            if (down) {
                buttons = buttons or button
                lastButtonDownMs = System.currentTimeMillis()
                sendRaw(0, 0, 0, silentOnFail = false)
            } else {
                val elapsed = System.currentTimeMillis() - lastButtonDownMs
                if (elapsed in 0L..39L) {
                    try {
                        Thread.sleep(40L - elapsed)
                    } catch (_: InterruptedException) {
                        // ignore
                    }
                }
                buttons = buttons and button.inv()
                sendRaw(0, 0, 0, silentOnFail = false)
            }
        }
    }

    fun click(button: Int) {
        if (sendExecutor.isShutdown) return
        sendExecutor.execute {
            buttons = buttons or button
            lastButtonDownMs = System.currentTimeMillis()
            sendRaw(0, 0, 0, silentOnFail = false)
            try {
                Thread.sleep(40L)
            } catch (_: InterruptedException) {
                // ignore
            }
            buttons = buttons and button.inv()
            sendRaw(0, 0, 0, silentOnFail = false)
        }
    }

    /** Android TV uyumlu HID klavye tuşu (ör. Escape=0x29). */
    fun sendKeyboardKey(usage: Byte) {
        if (sendExecutor.isShutdown) return
        sendExecutor.execute {
            val target = host
            val proxy = hid
            if (target == null || proxy == null) {
                notifyDisconnected()
                return@execute
            }
            if (protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE) {
                click(2)
                return@execute
            }
            val down = byteArrayOf(0, 0, usage, 0, 0, 0, 0)
            val up = ByteArray(7)
            val ok = runCatching { proxy.sendReport(target, KEYBOARD_REPORT_ID, down) }.getOrDefault(false)
            if (!ok) {
                // Klavye raporu reddedilirse klasik sağ tık geri dönüşü
                click(2)
                return@execute
            }
            try {
                Thread.sleep(40L)
            } catch (_: InterruptedException) {
                // ignore
            }
            runCatching { proxy.sendReport(target, KEYBOARD_REPORT_ID, up) }
        }
    }

    private fun report(status: String) {
        lastStatus = status
        CastDiagLogger.log("MOUSE", status)
        val name = host?.let { runCatching { it.name }.getOrNull() ?: it.address }
        val shown = lastErrorText ?: status
        onState?.invoke(name, shown)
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
        isRegistered = false
        registering = false
        pendingDevice = null
        lastErrorText = null
        sendExecutor.shutdownNow()
        callbackExecutor.shutdownNow()
    }

    private companion object {
        const val KEYBOARD_REPORT_ID = 1
        const val MOUSE_REPORT_ID = 2

        // Referans "Bluetooth Klavye & Fare 6.26.5" APK'sından çıkarılan birebir HID tanımlayıcısı:
        // Report ID 1: Klavye (47 bayt)
        // Report ID 2: Fare (63 bayt: 5 tuş + 3 bit dolgu + X, Y, Wheel, AC Pan)
        val DESCRIPTOR = intArrayOf(
            // --- Keyboard (Report ID 1) ---
            0x05, 0x01, 0x09, 0x06, 0xA1, 0x01,
            0x85, KEYBOARD_REPORT_ID,
            0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
            0x75, 0x08, 0x95, 0x01, 0x81, 0x01,
            0x75, 0x08, 0x95, 0x05, 0x15, 0x00, 0x25, 0xFF,
            0x05, 0x07, 0x19, 0x00, 0x29, 0xFF, 0x81, 0x00,
            0xC0,
            // --- Mouse (Report ID 2) ---
            0x05, 0x01, 0x09, 0x02, 0xA1, 0x01,
            0x85, MOUSE_REPORT_ID,
            0x09, 0x01, 0xA1, 0x00,
            0x05, 0x09, 0x19, 0x01, 0x29, 0x05,
            0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x05, 0x81, 0x02,
            0x75, 0x03, 0x95, 0x01, 0x81, 0x01,
            0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38,
            0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
            0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06,
            0xC0, 0xC0
        ).map { it.toByte() }.toByteArray()
    }
}
