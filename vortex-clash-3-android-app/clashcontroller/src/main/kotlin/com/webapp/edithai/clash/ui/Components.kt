package com.webapp.edithai.clash.ui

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.webapp.edithai.clash.core.Level

/** A glossy dark card: a faint highlight at the top, a thin edge, rounded corners. */
@Composable
internal fun GlassCard(modifier: Modifier = Modifier, accent: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Glass.FillStrong, Glass.Fill)))
            .border(BorderStroke(1.dp, accent ?: Glass.Edge), shape)
            .padding(16.dp),
        content = content,
    )
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = Glass.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
}

@Composable
internal fun SubHeading(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, color = Glass.Muted2, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Body(text: String, modifier: Modifier = Modifier, color: Color = Glass.Text) {
    Text(text, modifier, color = color, fontSize = 15.sp, lineHeight = 21.sp)
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier, color: Color = Glass.Muted) {
    Text(text, modifier, color = color, fontSize = 13.sp, lineHeight = 18.sp)
}

@Composable
internal fun Mono(text: String, modifier: Modifier = Modifier, color: Color = Glass.Soft) {
    Text(text, modifier, color = color, fontSize = 13.sp, lineHeight = 18.sp, fontFamily = FontFamily.Monospace)
}

@Composable
internal fun Gap(height: Int = 12) { Spacer(Modifier.height(height.dp)) }

@Composable
internal fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(12.dp).clip(CircleShape).background(color))
}

/** A coloured dot, a title and one line of detail: used for the setup checklist and the health checks. */
@Composable
internal fun StatusRow(title: String, detail: String, level: Level) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        StatusDot(Glass.of(level), Modifier.padding(top = 5.dp))
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Caption(detail)
        }
    }
}

@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(48.dp), enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Glass.Violet, contentColor = Color.White),
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
internal fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(48.dp), enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Glass.Edge),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Glass.Text),
    ) { Text(text, fontSize = 15.sp) }
}

@Composable
internal fun DangerButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, modifier = modifier.fillMaxWidth().height(48.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF8E2A3C), contentColor = Color.White),
    ) { Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
}

/** Choose one of a few options (a plain row of buttons, so it needs no experimental API). */
@Composable
internal fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Glass.Fill).border(BorderStroke(1.dp, Glass.Edge), shape).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(11.dp))
                    .background(if (on) Glass.Violet else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 11.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) Color.White else Glass.Muted2, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
internal fun LabeledSwitch(title: String, caption: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = Glass.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Caption(caption)
        }
        Switch(
            checked = checked, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Glass.Violet, checkedThumbColor = Color.White),
        )
    }
}

/** A row of small blocks that fill from the left, like an elixir bar. */
@Composable
internal fun MeterBar(fraction: Float, segments: Int = 10, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(12.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        for (i in 0 until segments) {
            val on = fraction * segments > i + 0.01f
            Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(4.dp)).background(if (on) Glass.Magenta else Glass.Fill))
        }
    }
}

/** A coloured pill with a short label. */
@Composable
internal fun Pill(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Text(
        text, modifier.clip(shape).background(color.copy(alpha = 0.18f)).border(BorderStroke(1.dp, color.copy(alpha = 0.6f)), shape)
            .padding(horizontal = 12.dp, vertical = 5.dp),
        color = color, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold,
    )
}

/** The microphone symbol, drawn so no icon library is needed. */
@Composable
internal fun MicIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val capW = w * 0.34f
        // the capsule
        drawRoundRect(
            color = color, topLeft = Offset((w - capW) / 2f, h * 0.10f), size = Size(capW, h * 0.46f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(capW / 2f, capW / 2f),
        )
        // the holder
        val stroke = Stroke(width = w * 0.07f, cap = StrokeCap.Round)
        drawArc(
            color = color, startAngle = 0f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset(w * 0.22f, h * 0.30f), size = Size(w * 0.56f, h * 0.44f), style = stroke,
        )
        drawLine(color, Offset(w * 0.5f, h * 0.74f), Offset(w * 0.5f, h * 0.90f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.34f, h * 0.90f), Offset(w * 0.66f, h * 0.90f), strokeWidth = w * 0.07f, cap = StrokeCap.Round)
    }
}

/** A text box that matches the dark cards. */
@Composable
internal fun GlassField(value: String, onChange: (String) -> Unit, placeholder: String, minLines: Int = 1, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = value, onValueChange = onChange, modifier = modifier.fillMaxWidth(), minLines = minLines,
        placeholder = { Text(placeholder, color = Glass.Muted, fontSize = 14.sp) },
        textStyle = androidx.compose.ui.text.TextStyle(color = Glass.Text, fontSize = 15.sp),
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Glass.Text, unfocusedTextColor = Glass.Text,
            focusedBorderColor = Glass.Violet, unfocusedBorderColor = Glass.Edge, cursorColor = Glass.Soft,
        ),
    )
}

/** A thin progress bar for the voice pack download. */
@Composable
internal fun ProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    LinearProgressIndicator(
        progress = { fraction.coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
        color = Glass.Magenta, trackColor = Glass.Fill,
    )
}

/** One bullet line. */
@Composable
internal fun Bullet(text: String, color: Color = Glass.Muted2) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Text("•", color = Glass.Violet, fontSize = 15.sp, modifier = Modifier.padding(end = 8.dp))
        Text(text, color = color, fontSize = 14.sp, lineHeight = 20.sp)
    }
}
