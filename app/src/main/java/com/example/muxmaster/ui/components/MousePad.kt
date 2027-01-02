package com.example.muxmaster.ui.components

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.muxmaster.cast.HidMouse
import kotlin.math.abs
import kotlin.math.hypot

private val PadColor = Color(0xFF1C1D22)
private val KeyColor = Color(0xFF2A2B30)
private val ChipColor = Color(0xFF23252C)
private val Faint = Color(0xFF7A7D87)
private val ErrorBg = Color(0xFF3A1F22)
private val ErrorFg = Color(0xFFFFB4AB)

/**
 * Parmak izi konumu yalnızca Canvas'ın çizim (Draw) aşamasında okunur.
 * Sürükleme sırasında Compose layout / recomposition ÇALIŞMAZ -> 120Hz akıcılık, sıfır ekstra güç tüketimi.
 */
@Stable
private class TouchDotState {
    var position by mutableStateOf<Offset?>(null)
}

@SuppressLint("MissingPermission", "InlinedApi")
@Composable
fun MousePanel(mouse: HidMouse) {
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val permissions = if (Build.VERSION.SDK_INT >= 31) {
        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
    } else {
        emptyArray()
    }
    var allowed by remember {
        mutableStateOf(permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
    }
    var name by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Hazırlanıyor…") }
    var menuOpen by remember { mutableStateOf(false) }
    var pairDialogOpen by remember { mutableStateOf(false) }

    val touchDot = remember { TouchDotState() }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        allowed = result.values.all { it }
    }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    LaunchedEffect(Unit) { if (!allowed) ask.launch(permissions) }
    DisposableEffect(allowed, mouse) {
        mouse.onState = { device, text ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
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

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, allowed, mouse) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && allowed && name == null) {
                mouse.start()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val isError = status.startsWith("HID raporu") ||
        status.startsWith("Fare kapandı") ||
        status.startsWith("Fare kaydedilemedi") ||
        status.startsWith("Bağlanılamadı") ||
        status.startsWith("Bağlı cihaz yok") ||
        status.startsWith("Bluetooth bağlantısı")

    val chipLabel = when {
        !allowed -> "Bluetooth izni ver"
        name != null -> name!!
        status == "Bağlanıyor…" -> "Bağlanıyor…"
        else -> "Cihaz seç"
    }

    Column(
        Modifier
            .fillMaxSize()
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Üstte tek satırlık kompakt cihaz seçici (açılır menü + yeni cihaz kurulumu)
        Box(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ChipColor)
                    .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(12.dp))
                    .clickable {
                        if (!allowed) {
                            ask.launch(permissions)
                        } else {
                            menuOpen = true
                        }
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (name != null) Icons.Filled.BluetoothConnected else Icons.Filled.Bluetooth,
                    contentDescription = null,
                    tint = if (name != null) Color(0xFF7CD992) else Color(0xFFA8C7FA),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = chipLabel,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = Icons.Filled.ArrowDropDown,
                    contentDescription = "Cihaz listesi",
                    tint = Faint,
                    modifier = Modifier.size(22.dp)
                )
            }

            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier
                    .widthIn(min = 240.dp, max = 360.dp)
                    .background(Color(0xFF23252C))
            ) {
                val paired = remember(menuOpen, allowed) {
                    if (allowed) mouse.devices() else emptyList()
                }
                paired.forEach { device ->
                    val label = device.name ?: device.address
                    val connected = name != null && name == label
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = label,
                                color = if (connected) Color(0xFF7CD992) else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (connected) Icons.Filled.Check else Icons.Filled.Tv,
                                contentDescription = null,
                                tint = if (connected) Color(0xFF7CD992) else Faint,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = {
                            menuOpen = false
                            mouse.connect(device)
                        }
                    )
                }
                if (paired.isNotEmpty()) {
                    HorizontalDivider(color = Color(0x1FFFFFFF))
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "+ Yeni cihaz bağla",
                            color = Color(0xFFA8C7FA)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = null,
                            tint = Color(0xFFA8C7FA),
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        menuOpen = false
                        pairDialogOpen = true
                    }
                )
            }
        }

        // Yalnızca hata varsa ince tek satırlık uyarı göster; dokunmatik alanı daraltma.
        if (isError && name == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(ErrorBg)
                    .clickable {
                        if (allowed) mouse.start() else ask.launch(permissions)
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Filled.BluetoothDisabled,
                    contentDescription = null,
                    tint = ErrorFg,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = status,
                    color = ErrorFg,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Orijinal uygulamadaki gibi ekranın neredeyse tamamını kaplayan büyük touchpad
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(PadColor)
                .border(1.dp, Color(0x18FFFFFF), RoundedCornerShape(22.dp))
        ) {
            // Ana dokunma alanı (sağdaki ince kaydırma şeridine yer bırakır)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = 36.dp)
                    .pointerInput(mouse) {
                        touchpad(mouse, density, touchDot)
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.Mouse,
                    contentDescription = "Dokunmatik alan",
                    modifier = Modifier.size(34.dp),
                    tint = Faint.copy(alpha = 0.55f)
                )
            }

            // Parmak izleme noktası: sadece Draw aşamasında çizilir (120Hz, 0 recomposition)
            Canvas(Modifier.fillMaxSize().padding(end = 36.dp)) {
                val dot = touchDot.position ?: return@Canvas
                drawCircle(
                    color = Color.White.copy(alpha = 0.28f),
                    radius = 12.dp.toPx(),
                    center = dot
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.7f),
                    radius = 4.dp.toPx(),
                    center = dot
                )
            }

            // Sağ kenardaki ince dikey kaydırma şeridi
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(34.dp)
                    .fillMaxHeight()
                    .pointerInput(mouse) {
                        detectVerticalDragGestures { change, amount ->
                            change.consume()
                            mouse.move(0f, 0f, amount / (16f * density))
                        }
                    }
                    .padding(vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Filled.KeyboardArrowUp, "Kaydır", Modifier.size(18.dp), tint = Faint)
                Box(
                    Modifier
                        .width(2.dp)
                        .weight(1f)
                        .padding(vertical = 6.dp)
                        .background(Color(0x28FFFFFF), RoundedCornerShape(1.dp))
                )
                Icon(Icons.Filled.KeyboardArrowDown, "Kaydır", Modifier.size(18.dp), tint = Faint)
            }
        }

        // Alt tıklama tuşları (sol / sağ tık)
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp),
            Arrangement.spacedBy(8.dp)
        ) {
            MouseKey(mouse, 1, "Tıkla", Modifier.weight(1f))
            MouseKey(mouse, 2, "Geri", Modifier.weight(1f))
        }
    }

    if (pairDialogOpen) {
        AlertDialog(
            onDismissRequest = { pairDialogOpen = false },
            containerColor = Color(0xFF1F2128),
            titleContentColor = Color.White,
            textContentColor = Color(0xFFD0D3DC),
            title = { Text("Yeni cihaz bağla") },
            text = {
                Text(
                    "Android güvenlik kuralları gereği ilk fare eşleştirmesi TV üzerinden başlatılır. " +
                        "Görünür ol'a basın ve TV'de Ayarlar > Uzaktan kumandalar ve aksesuarlar > " +
                        "Aksesuar ekle menüsünden bu cihazı seçin. Eşleştikten sonra listeden tek tıkla " +
                        "ve otomatik olarak bağlanır.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = {
                    pairDialogOpen = false
                    if (!allowed) {
                        ask.launch(permissions)
                    } else {
                        mouse.start()
                        runCatching {
                            discoverable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE))
                        }
                    }
                }) { Text("Görünür ol") }
            },
            dismissButton = {
                TextButton(onClick = { pairDialogOpen = false }) { Text("Kapat") }
            }
        )
    }
}

@Composable
private fun MouseKey(mouse: HidMouse, button: Int, label: String, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    var pressed by remember { mutableStateOf(false) }
    val bgColor = if (pressed) Color(0xFF3E424D) else KeyColor
    Box(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(18.dp))
            .background(bgColor)
            .pointerInput(mouse, button) {
                detectTapGestures(onPress = {
                    pressed = true
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (!mouse.isConnected()) {
                        mouse.notifyDisconnected()
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                        }
                        return@detectTapGestures
                    }
                    if (button == 2) {
                        // Geri butonu: sağ tık raporunu güvenilir süreyle gönder
                        mouse.button(2, true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                            mouse.button(2, false)
                        }
                    } else {
                        mouse.button(button, true)
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                            mouse.button(button, false)
                        }
                    }
                })
            },
        contentAlignment = Alignment.Center
    ) { Text(label, color = if (pressed) Color(0xFFA8C7FA) else Color.White) }
}

/**
 * Tek parmak: imleç (120Hz sıfır gecikmeli Draw-phase izleme).
 * Tek dokunma: sol tık. İki parmak: kaydırma. İki parmakla dokunma: sağ tık.
 */
private suspend fun PointerInputScope.touchpad(
    mouse: HidMouse,
    scale: Float,
    dot: TouchDotState
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        dot.position = down.position
        var travel = 0f
        var fingers = 1
        var end = down.uptimeMillis
        try {
            do {
                val event = awaitPointerEvent()
                val changes = event.changes
                var pressedCount = 0
                var primary = changes[0]
                for (i in changes.indices) {
                    val c = changes[i]
                    if (c.pressed) {
                        if (pressedCount == 0) primary = c
                        pressedCount++
                    }
                    if (c.uptimeMillis > end) end = c.uptimeMillis
                }
                if (pressedCount > fingers) fingers = pressedCount
                dot.position = if (pressedCount > 0) primary.position else null

                val delta = primary.positionChange()
                val adx = abs(delta.x)
                val ady = abs(delta.y)
                travel += adx + ady

                if (adx > 0f || ady > 0f) {
                    if (fingers >= 2) {
                        mouse.move(0f, 0f, delta.y / (16f * scale))
                    } else {
                        val x = delta.x / scale
                        val y = delta.y / scale
                        val gain = 1.4f + minOf(hypot(x, y) / 8f, 2.0f)
                        mouse.move(x * gain, y * gain)
                    }
                }
                for (i in changes.indices) {
                    changes[i].consume()
                }
            } while (pressedCount > 0)

            if (travel < 10f * scale && end - down.uptimeMillis < 260) {
                mouse.click(if (fingers >= 2) 2 else 1)
            }
        } finally {
            dot.position = null
        }
    }
}
