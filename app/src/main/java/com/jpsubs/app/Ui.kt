package com.jpsubs.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------- palette
object Palette {
    val Ink = Color(0xFF07060F)
    val Violet = Color(0xFF8B5CF6)
    val Pink = Color(0xFFF472B6)
    val Cyan = Color(0xFF22D3EE)
    val Text = Color(0xFFF5F3FF)
    val SubText = Color(0xB3E9E4FF)
    val Faint = Color(0x66E9E4FF)
    val Accent = Brush.linearGradient(listOf(Violet, Pink))
}

/** Frosted glass surface: translucent fill + light edge. */
fun Modifier.glass(shape: Shape = RoundedCornerShape(28.dp), strength: Float = 1f): Modifier = this
    .clip(shape)
    .background(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.13f * strength), Color.White.copy(alpha = 0.04f * strength))))
    .border(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f))), shape)

/** Slowly drifting colour blobs behind the glass (the "aurora"). */
@Composable
fun AuroraBackground(active: Boolean) {
    val t = rememberInfiniteTransition(label = "aurora")
    val a by t.animateFloat(0f, 1f, infiniteRepeatable(tween(14000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by t.animateFloat(0f, 1f, infiniteRepeatable(tween(19000, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val glow by animateFloatAsState(if (active) 1f else 0.65f, tween(900), label = "glow")
    Box(Modifier.fillMaxSize().background(Palette.Ink)) {
        Canvas(Modifier.fillMaxSize().blur(90.dp)) {
            val w = size.width; val h = size.height
            drawCircle(Palette.Violet.copy(alpha = 0.55f * glow), radius = w * 0.55f,
                center = Offset(w * (0.15f + 0.3f * a), h * (0.18f + 0.1f * b)))
            drawCircle(Palette.Pink.copy(alpha = 0.40f * glow), radius = w * 0.45f,
                center = Offset(w * (0.95f - 0.35f * b), h * (0.45f + 0.15f * a)))
            drawCircle(Palette.Cyan.copy(alpha = 0.28f * glow), radius = w * 0.5f,
                center = Offset(w * (0.3f + 0.4f * b), h * (0.92f - 0.12f * a)))
        }
        // subtle vignette so text stays readable
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Palette.Ink.copy(alpha = 0.55f)))))
    }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().glass().padding(20.dp), content = content)
}

@Composable
fun SectionTitle(text: String) {
    Text(text.uppercase(), color = Palette.Faint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.6.sp, modifier = Modifier.padding(bottom = 12.dp))
}

/** The big round start/stop button with a breathing glow while running. */
@Composable
fun PowerOrb(on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "orb")
    val pulse by t.animateFloat(0.85f, 1.12f, infiniteRepeatable(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    val press = remember { MutableInteractionSource() }
    val glowAlpha by animateFloatAsState(if (on) 0.75f else 0.25f, tween(600), label = "g")
    Box(
        Modifier.size(196.dp).drawBehind {
            val r = size.minDimension / 2f * (if (on) pulse else 1f)
            drawCircle(Brush.radialGradient(listOf(Palette.Pink.copy(alpha = glowAlpha), Color.Transparent), radius = r), radius = r)
        },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(140.dp).clip(CircleShape)
                .background(if (on) Palette.Accent else Brush.linearGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.05f))))
                .border(1.5.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.6f), Color.White.copy(alpha = 0.08f))), CircleShape)
                .clickable(interactionSource = press, indication = null, enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Canvas(Modifier.size(46.dp)) {
                val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
                val c = if (enabled) Color.White else Color.White.copy(alpha = 0.35f)
                drawArc(c, startAngle = -60f, sweepAngle = 300f, useCenter = false, style = stroke)
                drawLine(c, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height * 0.45f),
                    strokeWidth = 5.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}

/** Two-option pill switch with a sliding gradient highlight. */
@Composable
fun Segmented(options: List<String>, selected: Int, enabled: Boolean, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().glass(RoundedCornerShape(18.dp), 0.8f).padding(4.dp)) {
        options.forEachIndexed { i, label ->
            val sel = i == selected
            val fg by animateColorAsState(if (sel) Color.White else Palette.SubText, label = "fg")
            Box(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (sel) Palette.Accent else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent)))
                    .clickable(enabled = enabled) { onSelect(i) },
                contentAlignment = Alignment.Center
            ) { Text(label, color = fg, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
        }
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = Palette.SubText, fontSize = 12.5.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White, checkedTrackColor = Palette.Violet,
                uncheckedThumbColor = Color.White.copy(alpha = 0.8f), uncheckedTrackColor = Color.White.copy(alpha = 0.12f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.25f)
            )
        )
    }
}

@Composable
fun Chip(text: String) {
    Text(text, color = Palette.Text, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.glass(RoundedCornerShape(50), 0.9f).padding(horizontal = 12.dp, vertical = 6.dp))
}

/** Preview of how subtitles will look over a video. */
@Composable
fun SubtitlePreview(sizeSp: Float) {
    Box(
        Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1E293B), Color(0xFF3B0764), Color(0xFF0F172A)))),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            Modifier.padding(bottom = 14.dp).clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(Color(0xB3221B3A), Color(0xB30F0C1D))))
                .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("I told you I'd come back for you.", color = Color.White, fontSize = sizeSp.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun Bullet(text: String) {
    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(Palette.Accent))
        Spacer(Modifier.width(10.dp))
        Text(text, color = Palette.SubText, fontSize = 13.5.sp, lineHeight = 19.sp)
    }
}

@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(52.dp).clip(RoundedCornerShape(16.dp)).background(Palette.Accent).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
}

@Composable
fun GhostButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(52.dp).glass(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { Text(text, color = Palette.Text, fontWeight = FontWeight.Medium, fontSize = 15.sp) }
}

@Suppress("unused")
@Composable
fun VSpace(h: Int) = Spacer(Modifier.height(h.dp))
