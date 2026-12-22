package com.example.muxmaster.ui.components

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.muxmaster.cast.AtvRemote
import java.util.concurrent.Executors

@Composable
fun TvRemoteButton(modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = modifier) {
        Icon(Icons.Filled.SettingsRemote, "TV kumandası", tint = Color.White)
    }
    if (open) TvRemoteDialog { open = false }
}

@Composable
private fun TvRemoteDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val remote = remember { AtvRemote(context.applicationContext) }
    val io = remember { Executors.newSingleThreadExecutor() }
    val devices = remember { mutableStateMapOf<String, String>() } // host -> ad
    var host by remember { mutableStateOf<String?>(null) }
    var needsCode by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("TV aranıyor…") }
    var input by remember { mutableStateOf("") }

    fun run(block: () -> Unit) {
        if (io.isShutdown) return
        io.execute {
            runCatching(block).onFailure {
                ready = remote.connected
                status = "Hata: ${it.message ?: it.javaClass.simpleName}"
            }
        }
    }

    fun connect(h: String) = run {
        status = "Bağlanıyor…"
        remote.connect(h) {
            ready = false
            status = "Bağlantı koptu. TV'ye tekrar dokunun."
        }
        ready = true
        status = "Bağlı"
    }

    fun pair(h: String) = run {
        ready = false
        status = "Eşleştirme başlatılıyor…"
        remote.startPairing(h)
        needsCode = true
        status = "TV ekranındaki 6 haneli kodu girin"
    }

    fun choose(h: String) {
        host = h
        needsCode = false
        input = ""
        if (remote.isPaired(h)) connect(h) else pair(h)
    }

    fun press(code: Int) = run { remote.key(code) }

    DisposableEffect(Unit) {
        val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                status = "Arama başlatılamadı ($errorCode)"
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            @Suppress("DEPRECATION")
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val address = info.host?.hostAddress ?: return
                        devices[address] = info.serviceName
                        if (host == null) status = "TV'nizi seçin"
                    }
                })
            }
        }
        runCatching { nsd.discoverServices("_androidtvremote2._tcp", NsdManager.PROTOCOL_DNS_SD, listener) }
        onDispose {
            runCatching { nsd.stopServiceDiscovery(listener) }
            io.execute { remote.close() }
            io.shutdown()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Color(0xFF121317), contentColor = Color.White) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundKey(Icons.Filled.Close, "Kapat", 44) { onDismiss() }
                    Text(devices[host] ?: "TV Kumandası", Modifier.weight(1f).padding(start = 12.dp))
                    RoundKey(Icons.Filled.PowerSettingsNew, "Güç", 44) { press(KeyEvent.KEYCODE_POWER) }
                }
                Text(status, style = MaterialTheme.typography.bodySmall)
                devices.forEach { (address, name) ->
                    if (!ready) OutlinedButton(onClick = { choose(address) }) { Text(name) }
                }
                val h = host
                if (h != null && !ready && remote.isPaired(h)) {
                    TextButton(onClick = { pair(h) }) { Text("Yeniden eşleştir") }
                }
                if (needsCode || ready) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        singleLine = true,
                        label = { Text(if (needsCode) "Eşleştirme kodu" else "TV'ye yazı gönder") },
                        trailingIcon = {
                            IconButton(onClick = {
                                val value = input
                                if (needsCode && h != null) {
                                    run {
                                        remote.finishPairing(h, value)
                                        needsCode = false
                                        input = ""
                                        connect(h)
                                    }
                                } else if (value.isNotEmpty()) {
                                    input = ""
                                    run { remote.text(value) }
                                }
                            }) { Icon(Icons.Filled.Send, "Gönder") }
                        }
                    )
                }
                if (ready) {
                    RoundKey(Icons.Filled.KeyboardArrowUp, "Yukarı", 72) { press(KeyEvent.KEYCODE_DPAD_UP) }
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundKey(Icons.Filled.KeyboardArrowLeft, "Sol", 72) { press(KeyEvent.KEYCODE_DPAD_LEFT) }
                        RoundKey(Icons.Filled.Check, "Tamam", 104) { press(KeyEvent.KEYCODE_DPAD_CENTER) }
                        RoundKey(Icons.Filled.KeyboardArrowRight, "Sağ", 72) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
                    }
                    RoundKey(Icons.Filled.KeyboardArrowDown, "Aşağı", 72) { press(KeyEvent.KEYCODE_DPAD_DOWN) }
                    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        RoundKey(Icons.Filled.ArrowBack, "Geri", 64) { press(KeyEvent.KEYCODE_BACK) }
                        RoundKey(Icons.Filled.Home, "Ana ekran", 64) { press(KeyEvent.KEYCODE_HOME) }
                        RoundKey(Icons.Filled.PlayArrow, "Oynat / duraklat", 64) { press(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
                        RoundKey(Icons.Filled.VolumeOff, "Sessiz", 64) { press(KeyEvent.KEYCODE_VOLUME_MUTE) }
                        RoundKey(Icons.Filled.VolumeDown, "Sesi kıs", 64) { press(KeyEvent.KEYCODE_VOLUME_DOWN) }
                        RoundKey(Icons.Filled.VolumeUp, "Sesi aç", 64) { press(KeyEvent.KEYCODE_VOLUME_UP) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundKey(icon: ImageVector, label: String, size: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(size.dp).background(Color(0xFF2A2B30), CircleShape)) {
        Icon(icon, label, tint = Color.White)
    }
}
