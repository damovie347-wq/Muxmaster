package com.example.muxmaster.ui.components

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.muxmaster.cast.HidMouse
import kotlin.math.abs
import kotlin.math.hypot

private val PadColor = Color(0xFF1C1D22)
private val KeyColor = Color(0xFF2A2B30)
private val Faint = Color(0xFF6E7079)

@SuppressLint("MissingPermission", "InlinedApi")
@Composable
fun MousePanel(mouse: HidMouse) {
    val context = LocalContext.current
    val permissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    } else {
        emptyArray()
    }
    var allowed by remember {
        mutableStateOf(permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
    }
    var name by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Bluetooth izni gerekli") }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        allowed = result.values.all { it }
    }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    LaunchedEffect(Unit) { if (!allowed) ask.launch(permissions) }
    val mainHandler = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    DisposableEffect(allowed, mouse) {
        mouse.onState = { device, text ->
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                name = device
                status = text
            } else {
                mainHandler.post {
                    name = device
                    status = text
                }
            }
        }
        if (allowed) {
            mouse.start()
            mouse.emitCurrentState()
        }
        onDispose { mouse.onState = null }
    }

    // Panel yeniden açıldığında zaten bağlıysa izin verilmiş ve hazırdır
    Column(
        Modifier.fillMaxSize().padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val bluetooth = {
            if (!allowed) ask.launch(permissions) else mouse.start()
        }
        val headerText = when {
            status.startsWith("HID raporu") -> status
            name != null -> "Bağlı: $name"
            else -> status
        }
        Text(
            headerText,
            Modifier.align(Alignment.CenterHorizontally),
            color = if (status.startsWith("HID raporu")) Color(0xFFFFB4AB) else Color.White
        )
        if (name == null) {
            // Bağlı değilken seçenekler gizli menüde değil, doğrudan ekranda
            Column(
                Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (allowed) {
                    mouse.devices().forEach { device ->
                        OutlinedButton(
                            onClick = { mouse.connect(device) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(device.name ?: device.address) }
                    }
                }
                Button(
                    onClick = {
                        bluetooth()
                        if (allowed) {
                            runCatching {
                                discoverable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (allowed) "Yeni eşleştirme (görünür ol)" else "Bluetooth izni ver") }
                Text(
                    "İlk kurulum: düğmeye basın, TV'de Ayarlar > Uzaktan kumandalar ve aksesuarlar > " +
                        "Aksesuar ekle bölümünden bu cihazı seçin. Daha önce eşleşmişse önce eşleşmeyi silin.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Faint
                )
            }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
            var touchPos by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(PadColor, RoundedCornerShape(24.dp))
                    .pointerInput(mouse) {
                        touchpad(mouse, density) { pos -> touchPos = pos }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.Mouse, "Dokunmatik alan", Modifier.size(36.dp), tint = Faint)
                val dot = touchPos
                if (dot != null) {
                    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                        drawCircle(
                            color = Color.White.copy(alpha = 0.35f),
                            radius = 12.dp.toPx(),
                            center = dot
                        )
                    }
                }
            }
            Column(
                Modifier
                    .width(48.dp)
                    .fillMaxHeight()
                    .background(PadColor, RoundedCornerShape(24.dp))
                    .pointerInput(mouse) {
                        detectVerticalDragGestures { change, amount ->
                            change.consume()
                            mouse.move(0f, 0f, amount / (18f * density))
                        }
                    }
                    .padding(vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, "Kaydır", tint = Faint)
                Icon(Icons.Filled.KeyboardArrowDown, "Kaydır", tint = Faint)
            }
        }
        Row(Modifier.fillMaxWidth().height(72.dp), Arrangement.spacedBy(10.dp)) {
            MouseKey(mouse, 1, "Tıkla", Modifier.weight(1f))
            MouseKey(mouse, 2, "Geri", Modifier.weight(1f))
        }
    }
}

@Composable
private fun MouseKey(mouse: HidMouse, button: Int, label: String, modifier: Modifier) {
    Box(
        modifier
            .fillMaxHeight()
            .background(KeyColor, RoundedCornerShape(24.dp))
            .pointerInput(mouse) {
                detectTapGestures(onPress = {
                    mouse.button(button, true)
                    tryAwaitRelease()
                    mouse.button(button, false)
                })
            },
        contentAlignment = Alignment.Center
    ) { Text(label) }
}

/** Tek parmak: imleç. Dokunma: sol tık. İki parmak: kaydırma. İki parmakla dokunma: sağ tık. */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.touchpad(
    mouse: HidMouse,
    scale: Float,
    onTouchPos: (androidx.compose.ui.geometry.Offset?) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown()
        onTouchPos(down.position)
        var travel = 0f
        var fingers = 1
        var end = down.uptimeMillis
        try {
            do {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                fingers = maxOf(fingers, pressed.size)
                end = event.changes.maxOf { it.uptimeMillis }
                val primary = pressed.firstOrNull() ?: event.changes.first()
                onTouchPos(if (pressed.isNotEmpty()) primary.position else null)
                val delta = primary.positionChange()
                travel += abs(delta.x) + abs(delta.y)
                if (fingers >= 2) {
                    mouse.move(0f, 0f, delta.y / (18f * scale))
                } else {
                    val x = delta.x / scale
                    val y = delta.y / scale
                    // Hızlı kaydırmada imleç daha uzağa gider
                    val gain = 1.4f + minOf(hypot(x, y) / 8f, 2.0f)
                    mouse.move(x * gain, y * gain)
                }
                event.changes.forEach { it.consume() }
            } while (pressed.isNotEmpty())
            if (travel < 10f * scale && end - down.uptimeMillis < 260) {
                mouse.click(if (fingers >= 2) 2 else 1)
            }
        } finally {
            onTouchPos(null)
        }
    }
}
