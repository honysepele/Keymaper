package com.keymaper.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

val Purple = Color(0xFF8B3DFF)
val PurpleSoft = Color(0xFFB892FF)
val Ink = Color(0xFF07040F)
val InkSoft = Color(0xFF140A2B)

fun Modifier.glass(shape: Shape = RoundedCornerShape(26.dp)): Modifier = this
    .clip(shape)
    .background(Brush.linearGradient(listOf(Color(0x30FFFFFF), Color(0x0AFFFFFF))), shape)
    .border(1.dp, Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x12FFFFFF))), shape)

@Composable
fun AppBackground(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = Purple, background = Ink, surface = InkSoft)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(InkSoft, Ink)))
        ) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset((-90).dp, (-30).dp)
                    .size(300.dp)
                    .blur(90.dp, BlurredEdgeTreatment.Unbounded)
                    .background(Color(0x778B3DFF), CircleShape)
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(80.dp, 40.dp)
                    .size(320.dp)
                    .blur(100.dp, BlurredEdgeTreatment.Unbounded)
                    .background(Color(0x555E2BD9), CircleShape)
            )
            content()
        }
    }
}
