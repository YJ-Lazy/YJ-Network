// SPDX-License-Identifier: GPL-3.0
package io.nekohasekai.sfa.compose.screen.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

@Composable
internal fun NewYearGreeting() {
    @Suppress("DEPRECATION")
    val zh = LocalConfiguration.current.locale.language == "zh"
    val night = isSystemInDarkTheme()
    val gold = Color(0xFFFFDC91)
    val sky = if (night) listOf(Color(0xFF410F21), Color(0xFF781A30), Color(0xFFA63833))
        else listOf(Color(0xFF8F1125), Color(0xFFBC2631), Color(0xFFE85636))
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Brush.horizontalGradient(sky))) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val u = min(w / 340f, h / 112f)
            val sun = Offset(w - 66*u, h - 49*u)
            drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = .36f), Color.Transparent), sun, 59*u), 59*u, sun)
            drawCircle(gold, 26*u, sun)
            drawCircle(gold.copy(alpha = .6f), 30*u, sun, style = Stroke(.7f*u))
            // Fine gold rays over a cut-paper mountain silhouette.
            fun burst(x: Float, y: Float, radius: Float) {
                val center = Offset(x,y)
                repeat(20) { i ->
                    val angle = i * Math.PI / 10
                    val ray = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * radius
                    val end = if (i % 2 == 0) .83f else .61f
                    drawLine(gold.copy(alpha = .85f), center + ray * .24f, center + ray * end, u, StrokeCap.Round)
                    if (i % 2 == 0) drawCircle(gold, .95f*u, center + ray)
                }
            }
            burst(w - 129*u, 31*u, 23*u)
            burst(w - 17*u, 16*u, 15*u)
            repeat(3) { i ->
                val y = h - (17 - 7*i)*u
                val x = w - (94 - 37*i)*u
                val ridge = Path().apply {
                    moveTo(0f,h)
                    cubicTo(w*.48f,h, x-70*u,y+12*u, x-31*u,y-13*u)
                    lineTo(x-18*u,y-17*u)
                    lineTo(x,y-33*u)
                    lineTo(x+21*u,y-19*u)
                    cubicTo(x+37*u,y-20*u,w-12*u,y-2*u,w,y-20*u)
                    lineTo(w,h)
                    close()
                }
                drawPath(ridge, listOf(Color(0xFFC84B36), Color(0xFF962036), Color(0xFF64132B))[i])
                drawPath(ridge, gold.copy(alpha = .72f), style = Stroke(.8f*u))
            }
        }
        Column(Modifier.fillMaxWidth(.58f).padding(start = 20.dp, top = 15.dp, bottom = 20.dp)) {
            Text("2027  ·  01  /  01", color = gold, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
            Text(if (zh) "新年快乐" else "Happy New Year", color = Color(0xFFFFF6DE),
                fontSize = if (zh) 26.sp else 20.sp, fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Serif, letterSpacing = if (zh) 3.sp else 0.sp)
            Text(if (zh) "山海相连，岁岁平安" else "Stay connected in 2027", color = Color(0xFFFFE5BF), fontSize = 12.sp)
        }
    }
}
