package com.example.muxmaster.ui.components

import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import com.example.muxmaster.cast.HidMouse
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import kotlin.math.abs
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.example.muxmaster.cast.AtvRemote
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kumanda (Android TV Remote) ve Bluetooth fare oturumlarını uygulama genelinde canlı tutar.
 * Kullanıcı kumanda ↔ fare arasında geçtiğinde ya da paneli kapatıp açtığında hiçbir bağlantı kopmaz.
 */
private object RemoteSessionHolder {
    @Volatile private var remoteInstance: AtvRemote? = null
    @Volatile private var mouseInstance: HidMouse? = null
    @Volatile private var ioInstance: ScheduledExecutorService? = null
    var lastHost: String? = null
    var lastDevices: MutableMap<String, String> = mutableMapOf()

    fun remote(context: Context): AtvRemote =
        remoteInstance ?: synchronized(this) {
            remoteInstance ?: AtvRemote(context.applicationContext).also { remoteInstance = it }
        }

    fun mouse(context: Context): HidMouse =
        mouseInstance ?: synchronized(this) {
            mouseInstance ?: HidMouse(context.applicationContext).also { mouseInstance = it }
        }

    fun io(): ScheduledExecutorService =
        ioInstance?.takeIf { !it.isShutdown } ?: synchronized(this) {
            ioInstance?.takeIf { !it.isShutdown }
                ?: Executors.newSingleThreadScheduledExecutor { r ->
                    Thread(r, "tv-remote-ui-io").apply { isDaemon = true }
                }.also { ioInstance = it }
        }
}

@Composable
fun TvRemoteButton(modifier: Modifier = Modifier, tint: Color = Color.White) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Filled.SettingsRemote, "TV kumandası", tint = tint)
    }
    if (open) TvRemoteDialog { open = false }
}

@Composable
private fun TvRemoteDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val remote = remember { RemoteSessionHolder.remote(context) }
    val io: ScheduledExecutorService = remember { RemoteSessionHolder.io() }
    val closedByUser = remember { AtomicBoolean(false) }
    val reconnecting = remember { AtomicBoolean(false) }
    val reconnectAttempts = remember { AtomicInteger(0) }

    val devices = remember {
        mutableStateMapOf<String, String>().apply {
            putAll(RemoteSessionHolder.lastDevices)
            val savedHost = remote.lastHost()
            val savedName = remote.lastName()
            if (!savedHost.isNullOrBlank() && savedHost !in this) {
                this[savedHost] = savedName ?: savedHost
            }
        }
    } // host -> ad
    var host by remember { mutableStateOf(RemoteSessionHolder.lastHost ?: remote.lastHost()) }
    var needsCode by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(remote.connected) }
    var status by remember {
        mutableStateOf(
            when {
                remote.connected -> "Bağlı"
                devices.isNotEmpty() -> "TV'nizi seçin"
                else -> "TV aranıyor…"
            }
        )
    }
    var input by remember { mutableStateOf("") }

    fun ui(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    fun run(block: () -> Unit) {
        if (io.isShutdown) return
        io.execute {
            runCatching(block).onFailure {
                val msg = it.message ?: it.javaClass.simpleName
                val isConnected = remote.connected
                ui {
                    ready = isConnected
                    status = "Hata: $msg"
                }
            }
        }
    }

    lateinit var scheduleReconnect: (String) -> Unit

    fun connect(h: String, fromRetry: Boolean = false) {
        if (io.isShutdown || closedByUser.get()) return
        io.execute {
            if (closedByUser.get()) return@execute
            if (!fromRetry) {
                ui { status = "Bağlanıyor…" }
            }
            val result = runCatching {
                remote.connect(h) {
                    if (!closedByUser.get()) {
                        scheduleReconnect(h)
                    }
                }
            }
            if (result.isSuccess) {
                reconnectAttempts.set(0)
                reconnecting.set(false)
                RemoteSessionHolder.lastHost = h
                remote.saveLastDevice(h, RemoteSessionHolder.lastDevices[h] ?: remote.lastName())
                ui {
                    ready = true
                    status = "Bağlı"
                }
            } else {
                val err = result.exceptionOrNull()
                if (fromRetry && remote.isPaired(h) && !closedByUser.get()) {
                    reconnecting.set(false)
                    scheduleReconnect(h)
                } else {
                    reconnecting.set(false)
                    ui {
                        ready = false
                        status = "Hata: ${err?.message ?: err?.javaClass?.simpleName ?: "Bağlanılamadı"}"
                    }
                }
            }
        }
    }

    scheduleReconnect = { h ->
        if (!closedByUser.get() && remote.isPaired(h) && reconnecting.compareAndSet(false, true)) {
            val attempt = reconnectAttempts.incrementAndGet()
            if (attempt <= 3 && !io.isShutdown) {
                val delayMs = when (attempt) {
                    1 -> 800L
                    2 -> 1600L
                    else -> 2800L
                }
                runCatching {
                    io.schedule({
                        if (!closedByUser.get()) {
                            connect(h, fromRetry = true)
                        } else {
                            reconnecting.set(false)
                        }
                    }, delayMs, TimeUnit.MILLISECONDS)
                }.onFailure {
                    reconnecting.set(false)
                }
            } else {
                reconnecting.set(false)
                reconnectAttempts.set(0)
                ui {
                    ready = false
                    status = "Bağlantı koptu. TV'ye tekrar dokunun."
                }
            }
        }
    }

    fun pair(h: String) = run {
        reconnectAttempts.set(0)
        reconnecting.set(false)
        ui {
            ready = false
            status = "Eşleştirme başlatılıyor…"
        }
        remote.startPairing(h)
        ui {
            needsCode = true
            status = "TV ekranındaki 6 haneli kodu girin"
        }
    }

    fun choose(h: String) {
        host = h
        RemoteSessionHolder.lastHost = h
        remote.saveLastDevice(h, devices[h])
        needsCode = false
        input = ""
        reconnectAttempts.set(0)
        reconnecting.set(false)
        if (remote.isPaired(h)) connect(h) else pair(h)
    }

    fun press(code: Int, direction: Int = 3) {
        if (io.isShutdown) return
        val currentHost = host
        io.execute {
            val first = runCatching { remote.key(code, direction) }
            if (first.isFailure && currentHost != null && remote.isPaired(currentHost) && !closedByUser.get()) {
                // Bağlantı anlık koptuysa yeniden eşleştirme istemeden sessizce yeniden bağlanıp tuşu gönder.
                val reconnected = runCatching {
                    remote.connect(currentHost) {
                        if (!closedByUser.get()) scheduleReconnect(currentHost)
                    }
                    remote.key(code, direction)
                }
                if (reconnected.isSuccess) {
                    reconnectAttempts.set(0)
                    reconnecting.set(false)
                    ui {
                        ready = true
                        status = "Bağlı"
                    }
                } else {
                    scheduleReconnect(currentHost)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                ui { status = "Arama başlatılamadı ($errorCode)" }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            @Suppress("DEPRECATION")
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val address = info.host?.hostAddress ?: return
                        ui {
                            devices[address] = info.serviceName
                            RemoteSessionHolder.lastDevices[address] = info.serviceName
                            if (host == null && !remote.connected) status = "TV'nizi seçin"
                        }
                    }
                })
            }
        }
        runCatching { nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }
        onDispose {
            closedByUser.set(true)
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    LaunchedEffect(Unit) {
        val h = host ?: remote.lastHost()
        if (!remote.connected && h != null && remote.isPaired(h)) {
            connect(h, fromRetry = true)
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, remote) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val h = host ?: remote.lastHost()
                if (!closedByUser.get() && !remote.connected && h != null && remote.isPaired(h)) {
                    reconnectAttempts.set(0)
                    reconnecting.set(false)
                    connect(h, fromRetry = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var typing by remember { mutableStateOf(false) }
    var mouseMode by remember { mutableStateOf(false) }
    val mouse = remember { RemoteSessionHolder.mouse(context) }
    var typed by remember { mutableStateOf(TextFieldValue("")) }
    var hint by remember { mutableStateOf("") }
    var closedAt by remember { mutableStateOf(0L) }

    fun openKeyboard(value: String, label: String) {
        typed = TextFieldValue(value, TextRange(value.length))
        hint = label
        typing = true
    }

    fun closeKeyboard() {
        typing = false
        closedAt = System.currentTimeMillis()
    }

    /** Yalnızca değişen kısmı TV'ye gönderir: silinenler için DEL, eklenenler için metin. */
    fun type(next: TextFieldValue) {
        val old = typed.text
        val new = next.text
        typed = next
        if (old == new) return
        var same = old.commonPrefixWith(new).length
        if (same > 0 && old[same - 1].isHighSurrogate()) same--
        val deletions = old.codePointCount(same, old.length)
        val added = new.substring(same)
        run {
            repeat(deletions) { remote.key(KeyEvent.KEYCODE_DEL) }
            if (added.isNotEmpty()) remote.text(added)
        }
    }

    DisposableEffect(remote) {
        remote.onTextFocus = { value, label ->
            ui {
                // Kullanıcı klavyeyi yeni kapattıysa hemen geri açma
                if (!typing && System.currentTimeMillis() - closedAt > 2000) openKeyboard(value, label)
            }
        }
        onDispose { remote.onTextFocus = null }
    }

    val field: @Composable () -> Unit = {
        val h = host
        OutlinedTextField(
            value = input,
            onValueChange = { input = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
            label = { Text("Eşleştirme kodu") },
            trailingIcon = {
                IconButton(onClick = {
                    val value = input
                    if (h != null) {
                        run {
                            remote.finishPairing(h, value)
                            ui {
                                needsCode = false
                                input = ""
                                status = "Bağlanıyor…"
                            }
                            // TV'nin 6466 portunu yeni sertifikayla hazırlaması için kısa bekleme
                            try { Thread.sleep(250) } catch (_: InterruptedException) {}
                            connect(h)
                        }
                    }
                }) { Icon(Icons.Filled.Send, "Gönder") }
            }
        )
    }

    val configuration = LocalConfiguration.current
    Dialog(
        onDismissRequest = { if (typing && ready) closeKeyboard() else onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        val dialogView = LocalView.current
        SideEffect {
            val window = (dialogView.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setBackgroundDrawable(ColorDrawable(0xFF121317.toInt()))
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.attributes = window.attributes.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.MATCH_PARENT
                gravity = android.view.Gravity.FILL
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
                window.isStatusBarContrastEnforced = false
            }
            window.decorView.requestLayout()
        }
        LaunchedEffect(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.attributes = window.attributes.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.MATCH_PARENT
                gravity = android.view.Gravity.FILL
            }
            window.decorView.requestLayout()
        }
        Surface(Modifier.fillMaxSize(), color = Color(0xFF121317), contentColor = Color.White) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundKey(Icons.Filled.Close, "Kapat", 48.dp) { onDismiss() }
                    Text(
                        devices[host] ?: "TV Kumandası",
                        Modifier.weight(1f).padding(start = 12.dp),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    RoundKey(
                        if (mouseMode) Icons.Filled.Gamepad else Icons.Filled.Mouse,
                        if (mouseMode) "Yön tuşları" else "Fare",
                        48.dp
                    ) {
                        mouseMode = !mouseMode
                        typing = false
                    }
                    Spacer(Modifier.width(12.dp))
                    if (ready) {
                        RoundKey(Icons.Filled.Keyboard, "Klavye", 48.dp) {
                            if (typing) closeKeyboard() else openKeyboard("", "")
                        }
                        Spacer(Modifier.width(12.dp))
                        RoundKey(Icons.Filled.PowerSettingsNew, "Güç", 48.dp) { press(KeyEvent.KEYCODE_POWER) }
                    }
                }
                if (mouseMode && !typing) {
                    MousePanel(mouse)
                } else if (!ready) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(status)
                        devices.forEach { (address, name) ->
                            OutlinedButton(
                                onClick = { choose(address) },
                                modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp).height(60.dp)
                            ) { Text(name, style = MaterialTheme.typography.titleMedium) }
                        }
                        val h = host
                        if (h != null && remote.isPaired(h)) {
                            TextButton(onClick = { pair(h) }) { Text("Yeniden eşleştir") }
                        }
                        if (needsCode) field()
                    }
                } else if (typing) {
                    val focus = remember { FocusRequester() }
                    val softKeyboard = LocalSoftwareKeyboardController.current
                    LaunchedEffect(Unit) {
                        delay(150) // pencere odağı gelmeden klavye açılmıyor
                        focus.requestFocus()
                        softKeyboard?.show()
                    }
                    val style = MaterialTheme.typography.headlineSmall.copy(color = Color.White)
                    BasicTextField(
                        value = typed,
                        onValueChange = { type(it) },
                        modifier = Modifier.fillMaxSize().padding(24.dp).focusRequester(focus),
                        textStyle = style,
                        singleLine = true, // klavyede "Bitti" tuşu çıksın
                        cursorBrush = SolidColor(Color.White),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            press(KeyEvent.KEYCODE_ENTER)
                            closeKeyboard()
                        }),
                        decorationBox = { inner ->
                            Box {
                                if (typed.text.isEmpty()) {
                                    Text(hint.ifBlank { "Yazmaya başlayın" }, style = style.copy(color = Color.Gray))
                                }
                                inner()
                            }
                        }
                    )
                } else {
                    key(configuration.orientation, configuration.screenWidthDp, configuration.screenHeightDp) {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(vertical = 8.dp)) {
                            // Row/Column içinden dış kapsama erişilemediği için ölçüler burada alınır
                            val areaW = maxWidth
                            val areaH = maxHeight
                            val wide = areaW > areaH
                            if (wide) {
                                val pad = minOf(areaH * 0.78f, areaW * 0.38f, 440.dp).coerceAtLeast(120.dp)
                                val panel = minOf(areaW * 0.44f, 440.dp).coerceAtLeast(180.dp)
                                val keySize = minOf(panel / 5.5f, areaH / 4.8f, 76.dp).coerceAtLeast(40.dp)
                                Row(
                                    Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    DPad(pad) { code, dir -> press(code, dir) }
                                    Keys(panel, keySize) { press(it) }
                                }
                            } else {
                                val phone = areaW < 600.dp
                                val pad = if (phone) {
                                    minOf(areaW * 0.86f, areaH * 0.54f, 420.dp)
                                } else {
                                    minOf(areaW * 0.72f, areaH * 0.50f, 500.dp)
                                }.coerceAtLeast(140.dp)
                                val panel = minOf(areaW * if (phone) 0.94f else 0.88f, 560.dp)
                                val key = if (phone) areaW * 0.16f else (areaW * 0.12f).coerceIn(50.dp, 76.dp)
                                val keySize = minOf(key, areaH / 8.5f).coerceAtLeast(40.dp)
                                Column(
                                    Modifier.fillMaxSize().padding(horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    DPad(pad) { code, dir -> press(code, dir) }
                                    Keys(panel, keySize) { press(it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Google Home tarzı büyük yön tekeri: basılan dilim parlar, orta düğme içe çöker. */
@Composable
private fun DPad(size: Dp, press: (Int, Int) -> Unit) {
    val send by rememberUpdatedState(press)
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableIntStateOf(0) }
    var shown by remember { mutableIntStateOf(0) }
    val glow by animateFloatAsState(if (active != 0) 1f else 0f, tween(if (active != 0) 60 else 350), label = "glow")
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0xFF2A2B30))
            .drawBehind {
                val start = when (shown) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> -45f
                    KeyEvent.KEYCODE_DPAD_DOWN -> 45f
                    KeyEvent.KEYCODE_DPAD_LEFT -> 135f
                    KeyEvent.KEYCODE_DPAD_UP -> 225f
                    else -> return@drawBehind
                }
                drawArc(Color.White.copy(alpha = 0.18f * glow), start, 90f, useCenter = true)
            }
            .pointerInput(Unit) {
                detectTapGestures(onPress = { tap ->
                    val radius = this@pointerInput.size.width / 2f
                    val x = tap.x - radius
                    val y = tap.y - radius
                    val distance = x * x + y * y
                    if (distance <= radius * radius) {
                        val code = when {
                            distance < radius * radius * 0.2f -> KeyEvent.KEYCODE_DPAD_CENTER
                            abs(x) > abs(y) -> if (x > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                            else -> if (y > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                        }
                        active = code
                        shown = code
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (code == KeyEvent.KEYCODE_DPAD_CENTER) {
                            val longStarted = AtomicBoolean(false)
                            val holdJob = scope.launch {
                                delay(180L)
                                if (longStarted.compareAndSet(false, true)) {
                                    send(code, 1) // START_LONG
                                }
                            }
                            var released = false
                            try {
                                released = tryAwaitRelease()
                            } finally {
                                holdJob.cancel()
                                if (longStarted.get()) {
                                    send(code, 2) // END_LONG
                                } else if (released) {
                                    send(code, 3) // SHORT
                                }
                                active = 0
                            }
                        } else {
                            // Yön tuşları: anında gönder, basılı tutulursa hızlıca tekrarla
                            send(code, 3)
                            val repeatJob = scope.launch {
                                delay(350L)
                                while (true) {
                                    send(code, 3)
                                    delay(85L)
                                }
                            }
                            try {
                                tryAwaitRelease()
                            } finally {
                                repeatJob.cancel()
                                active = 0
                            }
                        }
                    }
                })
            }
    ) {
        val arrowPad = size * 0.075f
        val arrowSize = size * 0.14f
        Icon(Icons.Filled.KeyboardArrowUp, "Yukarı", Modifier.align(Alignment.TopCenter).padding(top = arrowPad).size(arrowSize))
        Icon(Icons.Filled.KeyboardArrowDown, "Aşağı", Modifier.align(Alignment.BottomCenter).padding(bottom = arrowPad).size(arrowSize))
        Icon(Icons.Filled.KeyboardArrowLeft, "Sol", Modifier.align(Alignment.CenterStart).padding(start = arrowPad).size(arrowSize))
        Icon(Icons.Filled.KeyboardArrowRight, "Sağ", Modifier.align(Alignment.CenterEnd).padding(end = arrowPad).size(arrowSize))
        val pressed = active == KeyEvent.KEYCODE_DPAD_CENTER
        val scale by animateFloatAsState(if (pressed) 0.9f else 1f, tween(90), label = "center")
        Box(
            Modifier
                .size(size * 0.44f)
                .align(Alignment.Center)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .background(Color(0xFFE2E3E8), CircleShape)
        )
    }
}

@Composable
private fun Keys(width: Dp, key: Dp, press: (Int) -> Unit) {
    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(key * 0.3f)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(key * 0.2f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PillKey(Icons.Filled.ArrowBack, "Geri", key * 0.42f, Modifier.weight(1f).height(key)) { press(KeyEvent.KEYCODE_BACK) }
            RoundKey(Icons.Filled.Home, "Ana ekran", key * 1.15f) { press(KeyEvent.KEYCODE_HOME) }
            PillKey(Icons.Filled.PlayArrow, "Oynat / duraklat", key * 0.42f, Modifier.weight(1f).height(key)) { press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundKey(Icons.Filled.VolumeOff, "Sessiz", key) { press(KeyEvent.KEYCODE_VOLUME_MUTE) }
            Spacer(Modifier.width(key * 0.2f))
            Row(Modifier.weight(1f).height(key).clip(CircleShape).background(Color(0xFF2A2B30))) {
                listOf(
                    Triple(Icons.Filled.VolumeDown, "Sesi kıs", KeyEvent.KEYCODE_VOLUME_DOWN),
                    Triple(Icons.Filled.VolumeUp, "Sesi aç", KeyEvent.KEYCODE_VOLUME_UP)
                ).forEach { (icon, label, code) ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight().clickable { press(code) },
                        contentAlignment = Alignment.Center
                    ) { Icon(icon, label, Modifier.size(key * 0.4f)) }
                }
            }
        }
    }
}

@Composable
private fun PillKey(icon: ImageVector, label: String, iconSize: Dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.clip(CircleShape).background(Color(0xFF2A2B30)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, label, Modifier.size(iconSize), tint = Color.White)
    }
}

@Composable
private fun RoundKey(icon: ImageVector, label: String, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(Color(0xFF2A2B30)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, label, Modifier.size(size * 0.42f), tint = Color.White)
    }
}
