package com.keymaper.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val Purple = Color(0xFF8B5CF6)
val PurpleSoft = Color(0xFFC4B5FD)
val Ink = Color(0xFF101318)
val Panel = Color(0xFF171D26)
val Surface = Color(0xFF1B222C)

fun Modifier.glass(shape: Shape = RoundedCornerShape(14.dp)): Modifier = this
    .clip(shape)
    .background(Surface, shape)
    .border(1.dp, Color(0x182E3B4D), shape)

@Composable
fun AppBackground(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Purple, background = Ink, surface = Surface)) {
        Box(Modifier.fillMaxSize().background(Ink)) { content() }
    }
}
