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

val Purple = Color(0xFF8B3DFF)
val PurpleSoft = Color(0xFFB892FF)
val Ink = Color(0xFF000000)
val Panel = Color(0xFF0E0E0E)
val Surface = Color(0xFF121212)

fun Modifier.glass(shape: Shape = RoundedCornerShape(18.dp)): Modifier = this
    .clip(shape)
    .background(Surface, shape)
    .border(1.dp, Color(0x1FFFFFFF), shape)

@Composable
fun AppBackground(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Purple, background = Ink, surface = Surface)) {
        Box(Modifier.fillMaxSize().background(Ink)) { content() }
    }
}
