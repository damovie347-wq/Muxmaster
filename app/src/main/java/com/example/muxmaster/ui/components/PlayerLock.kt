package com.example.muxmaster.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Ekran kilidi. Oynatıcının kök Box'ında EN SON çocuk olmalıdır ki tüm dokunuşları yutsun. */
@Composable
fun BoxScope.PlayerLock(buttonVisible: Boolean) {
    var locked by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf(false) }
    var armed by remember { mutableStateOf(false) }
    var taps by remember { mutableIntStateOf(0) }
    val circle = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape)

    if (!locked) {
        if (buttonVisible) {
            IconButton(
                onClick = { locked = true; armed = false; hint = true; taps++ },
                modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp).then(circle)
            ) { Icon(Icons.Filled.LockOpen, "Ekranı kilitle", tint = Color.White) }
        }
        return
    }

    BackHandler { hint = true; taps++ }
    LaunchedEffect(taps) {
        delay(3000)
        hint = false
        armed = false
    }
    Box(
        Modifier
            .matchParentSize()
            .pointerInput(Unit) { detectTapGestures { hint = true; taps++ } }
    ) {
        if (hint) {
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                IconButton(
                    onClick = {
                        if (armed) locked = false else armed = true
                        taps++
                    },
                    modifier = circle
                ) { Icon(Icons.Filled.Lock, "Kilidi aç", tint = Color.White) }
                if (armed) {
                    Text(
                        "Açmak için bir daha dokunun",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
