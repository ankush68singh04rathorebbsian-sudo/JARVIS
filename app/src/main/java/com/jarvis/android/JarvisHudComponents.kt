package com.jarvis.android

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object JarvisColors {
    val Bg = Color(0xFF040911)
    val BgDeep = Color(0xFF02060C)
    val Panel = Color(0xFF0A1524)
    val PanelElevated = Color(0xFF0F2034)
    val Border = Color(0xFF1A3A54)
    val BorderGlow = Color(0xFF2B6F8C)
    val Cyan = Color(0xFF32E6FF)
    val CyanSoft = Color(0xFF13485E)
    val Emerald = Color(0xFF34F5A6)
    val Amber = Color(0xFFFFB020)
    val Crimson = Color(0xFFFF5C77)
    val Text = Color(0xFFECFAFF)
    val Muted = Color(0xFF88A9BC)
}

internal enum class OrbState(val label: String, val primary: Color, val secondary: Color) {
    STANDBY("STANDBY", JarvisColors.Cyan, Color(0xFF0F5E7A)),
    LISTENING("LISTENING", JarvisColors.Emerald, JarvisColors.Cyan),
    THINKING("STREAMING", JarvisColors.Cyan, Color(0xFF5CE1FF)),
    ACTING("AUTOMATING", JarvisColors.Emerald, Color(0xFF14B87A)),
    CONFIRM("CONFIRM ACTION", JarvisColors.Amber, Color(0xFFFF7A00)),
    OFFLINE("OFFLINE", JarvisColors.Crimson, Color(0xFF8F2438))
}

@Composable
internal fun JarvisOrb(
    state: OrbState,
    subtitle: String,
    size: Dp = 176.dp,
    lowMemoryMode: Boolean = false,
    onClick: () -> Unit
) {
    val spinFast: Float
    val spinReverse: Float
    val pulse: Float
    if (lowMemoryMode && state == OrbState.STANDBY) {
        spinFast = 18f
        spinReverse = 340f
        pulse = 1.0f
    } else {
        val transition = rememberInfiniteTransition(label = "orb")
        spinFast = transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (state == OrbState.STANDBY) 14000 else 4200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "spinFast"
        ).value
        spinReverse = transition.animateFloat(
            initialValue = 360f,
            targetValue = 0f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (state == OrbState.STANDBY) 22000 else 7000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "spinReverse"
        ).value
        pulse = transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.08f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (state == OrbState.STANDBY) 2600 else 950, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse"
        ).value
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 12.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(size)
        ) {
            Canvas(modifier = Modifier.size(size)) {
                val r = this.size.minDimension / 2f
                val center = Offset(this.size.width / 2f, this.size.height / 2f)

                // Ambient radial glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            state.primary.copy(alpha = 0.24f * pulse),
                            state.secondary.copy(alpha = 0.08f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = r
                    ),
                    radius = r,
                    center = center
                )

                // Outer segmented reticle ring
                rotate(spinFast, center) {
                    val outerR = r * 0.86f
                    val topLeft = Offset(center.x - outerR, center.y - outerR)
                    val arcSize = Size(outerR * 2, outerR * 2)
                    for (angle in listOf(0f, 120f, 240f)) {
                        drawArc(
                            color = state.primary.copy(alpha = 0.72f),
                            startAngle = angle,
                            sweepAngle = 72f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = 5f, cap = StrokeCap.Round)
                        )
                    }
                }

                // Counter-rotating dashed inner ring
                rotate(spinReverse, center) {
                    val midR = r * 0.69f
                    val topLeft = Offset(center.x - midR, center.y - midR)
                    val arcSize = Size(midR * 2, midR * 2)
                    for (i in 0 until 8) {
                        drawArc(
                            color = state.secondary.copy(alpha = if (i % 2 == 0) 0.85f else 0.30f),
                            startAngle = i * 45f,
                            sweepAngle = 24f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = 4f, cap = StrokeCap.Round)
                        )
                    }
                }

                // Thin solid inner ring
                drawCircle(
                    color = state.primary.copy(alpha = 0.45f),
                    radius = r * 0.54f,
                    center = center,
                    style = Stroke(width = 2.5f)
                )

                // Glowing core
                val coreR = r * 0.34f * (0.94f + (pulse - 0.88f) * 0.5f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.92f),
                            state.primary.copy(alpha = 0.88f),
                            state.secondary.copy(alpha = 0.45f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = coreR * 1.35f
                    ),
                    radius = coreR * 1.35f,
                    center = center
                )
                drawCircle(
                    color = state.primary.copy(alpha = 0.95f),
                    radius = coreR * 0.52f,
                    center = center
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.label,
            color = state.primary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.4.sp,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = subtitle,
            color = JarvisColors.Muted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
internal fun HudCard(
    modifier: Modifier = Modifier,
    borderColor: Color = JarvisColors.Border,
    backgroundColor: Color = JarvisColors.Panel,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = backgroundColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
internal fun SectionHeader(title: String, badge: String? = null, badgeColor: Color = JarvisColors.Cyan) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = JarvisColors.Cyan,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.6.sp,
            fontFamily = FontFamily.Monospace
        )
        if (!badge.isNullOrBlank()) {
            StatusPill(text = badge, color = badgeColor)
        }
    }
}

@Composable
internal fun StatusPill(text: String, color: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = text,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            fontFamily = FontFamily.Monospace,
            maxLines = 1
        )
    }
}

@Composable
internal fun QuickChip(
    text: String,
    active: Boolean = false,
    accent: Color = JarvisColors.Cyan,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (active) accent.copy(alpha = 0.18f) else JarvisColors.PanelElevated,
        border = BorderStroke(1.dp, if (active) accent else JarvisColors.Border)
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
            color = if (active) accent else JarvisColors.Text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
internal fun ConfirmationBanner(
    request: PendingConfirmation,
    onAllow: () -> Unit,
    onDeny: () -> Unit
) {
    HudCard(
        borderColor = JarvisColors.Amber,
        backgroundColor = Color(0xFF1A1508)
    ) {
        SectionHeader(
            title = "SAFETY GATE • APPROVAL REQUIRED",
            badge = "FAIL-CLOSED",
            badgeColor = JarvisColors.Amber
        )
        Text(request.question, color = JarvisColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        if (request.reason.isNotBlank()) {
            Text("Reason: ${request.reason}", color = JarvisColors.Amber, fontSize = 11.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onDeny,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF7A2635),
                    contentColor = Color.White
                )
            ) { Text("DENY", fontWeight = FontWeight.Bold) }
            Button(
                onClick = onAllow,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = JarvisColors.Emerald,
                    contentColor = JarvisColors.Bg
                )
            ) { Text("ALLOW ONCE", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
internal fun AgentTimelineRow(step: AgentStep) {
    val (tag, color) = when (step.kind) {
        AgentStepKind.STATUS -> "SYS" to JarvisColors.Cyan
        AgentStepKind.PLAN -> "PLAN" to Color(0xFF8AB8FF)
        AgentStepKind.HIGHLIGHT -> "LOCK" to JarvisColors.Cyan
        AgentStepKind.EXEC -> "ACT" to JarvisColors.Emerald
        AgentStepKind.BLOCKED -> "SAFE" to JarvisColors.Amber
        AgentStepKind.CONFIRM -> "ASK" to JarvisColors.Amber
        AgentStepKind.SPEAK -> "SAY" to Color(0xFFC8A6FF)
        AgentStepKind.DONE -> "DONE" to JarvisColors.Emerald
        AgentStepKind.ERROR -> "ERR" to JarvisColors.Crimson
    }
    val time = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date(step.timestampMs))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(JarvisColors.Bg.copy(alpha = 0.65f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = tag,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier
                .width(36.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(color.copy(alpha = 0.14f))
                .padding(vertical = 2.dp, horizontal = 4.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(step.text, color = JarvisColors.Text, fontSize = 11.sp, lineHeight = 15.sp)
            Text(time, color = JarvisColors.Muted, fontSize = 9.sp, fontFamily = FontFamily.Monospace)
        }
    }
}
