package io.github.jhonfu.daodian.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import io.github.jhonfu.daodian.domain.Plan
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val colors @Composable get() = MaterialTheme.colorScheme

@Composable
internal fun Theme(content: @Composable () -> Unit) {
    val palette = if (isSystemInDarkTheme()) darkColorScheme(
        background = Color(0xFF101115), surface = Color(0xFF1D1F25), onSurface = Color(0xFFF2F3F8),
        onBackground = Color(0xFFF2F3F8), primary = Color(0xFF8DB7FF), onPrimary = Color(0xFF062B5F),
        secondaryContainer = Color(0xFF224574), onSecondaryContainer = Color(0xFFD9E7FF), primaryContainer = Color(0xFF1E355C), onSurfaceVariant = Color(0xFFB2B6C3),
        outlineVariant = Color(0xFF333640), secondary = Color(0xFFFFC374),
    ) else lightColorScheme(
        background = Color(0xFFF3F4F8), surface = Color.White, onSurface = Color(0xFF181B23),
        onBackground = Color(0xFF181B23), primary = Color(0xFF125FDB), onPrimary = Color.White,
        secondaryContainer = Color(0xFFDFEBFF), onSecondaryContainer = Color(0xFF094AB2), primaryContainer = Color(0xFFE7F0FF), onSurfaceVariant = Color(0xFF626978),
        outlineVariant = Color(0xFFE9EAF0), secondary = Color(0xFF985000),
    )
    MaterialTheme(colorScheme = palette, content = content)
}

internal fun minute(value: Int) = String.format(Locale.ROOT, "%02d:%02d", value / 60, value % 60)
internal fun stamp(value: Long, pattern: String = "M月d日 HH:mm") = Instant.ofEpochMilli(value)
    .atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern, Locale.CHINA))
internal fun Plan.lengthText() = buildString {
    if (duration >= 60) append("${duration / 60} 小时")
    if (duration % 60 != 0) append("${duration % 60} 分钟")
}

internal enum class Glyph { BACK, NEXT, APPS, BELL, CHECK, INFO, PLAY, MOON, SUN, CLOCK }

@Composable
internal fun GlyphIcon(icon: Glyph, modifier: Modifier = Modifier, tint: Color = colors.primary) {
    Canvas(modifier.size(23.dp)) {
        scale(size.minDimension / 24, pivot = Offset.Zero) {
            val stroke = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun line(x: Int, y: Int, x1: Int, y1: Int) = drawLine(tint, Offset(x.toFloat(), y.toFloat()),
                Offset(x1.toFloat(), y1.toFloat()), 1.8f, StrokeCap.Round)
            val mid = Offset(12f, 12f)
            fun ring() = drawCircle(tint, 9f, mid, style = stroke)
            when (icon) {
                Glyph.BACK -> { line(4, 12, 20, 12); line(4, 12, 11, 5); line(4, 12, 11, 19) }
                Glyph.NEXT -> { line(9, 6, 15, 12); line(15, 12, 9, 18) }
                Glyph.INFO -> { ring(); line(12, 11, 12, 16); drawCircle(tint, 1.15f, Offset(12f, 7.5f)) }
                Glyph.CLOCK -> { ring(); line(12, 7, 12, 12); line(12, 12, 16, 14) }
                Glyph.CHECK -> { ring(); line(8, 12, 11, 15); line(11, 15, 16, 9) }
                Glyph.PLAY -> { ring(); drawPath(Path().apply { moveTo(10f, 7.5f); lineTo(17f, 12f); lineTo(10f, 16.5f); close() }, tint) }
                Glyph.APPS -> for (x in listOf(3f, 13.5f)) for (y in listOf(3f, 13.5f)) {
                    drawRoundRect(tint, Offset(x, y), Size(7.5f, 7.5f), CornerRadius(2.2f), style = stroke)
                }
                Glyph.BELL -> {
                    drawPath(Path().apply {
                        moveTo(4f, 17f); lineTo(20f, 17f); cubicTo(16f, 12f, 21f, 4f, 12f, 4f)
                        cubicTo(3f, 4f, 8f, 12f, 4f, 17f); close()
                    }, tint, style = stroke)
                    line(12, 3, 12, 4); line(11, 20, 13, 20)
                }
                Glyph.MOON -> drawPath(Path().apply {
                    moveTo(12f, 3f); cubicTo(-1f, 4f, 1f, 21f, 12f, 21f)
                    cubicTo(17f, 21f, 20f, 18f, 21f, 13f); cubicTo(15f, 15f, 9f, 9f, 12f, 3f); close()
                }, tint, style = stroke)
                Glyph.SUN -> {
                    drawCircle(tint, 4.2f, mid, style = stroke)
                    for (index in 0..7) {
                        val a = index * Math.PI / 4
                        val vec = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                        drawLine(tint, mid + vec * 7f, mid + vec * 9.5f, 1.6f, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppIcon(pkg: String) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(108, 108).asImageBitmap() }.getOrNull()
        }
    }
    val icon = image
    if (icon == null) IconBox(Glyph.APPS) else Image(icon, null, Modifier.size(40.dp))
}

@Composable
internal fun IconBox(icon: Glyph) = Box(Modifier.size(38.dp).background(colors.primaryContainer,
    RoundedCornerShape(13.dp)), Alignment.Center) { GlyphIcon(icon, Modifier.size(21.dp)) }

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(23.dp), color = colors.surface) {
        Column(content = content)
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier, color: Color = colors.onSurfaceVariant) {
    Text(text, modifier, fontSize = 14.sp, lineHeight = 21.sp, color = color)
}

@Composable
internal fun Setting(title: String, detail: String? = null, icon: Glyph? = null, onClick: (() -> Unit)? = null,
                     trailing: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(onClick = onClick))
        .heightIn(min = 62.dp).padding(horizontal = 17.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon != null) IconBox(icon)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            if (!detail.isNullOrBlank()) Hint(detail, Modifier.padding(top = 3.dp))
        }
        if (trailing != null) trailing()
        if (onClick != null) GlyphIcon(Glyph.NEXT, Modifier.size(17.dp), colors.onSurfaceVariant)
    }
}

@Composable
internal fun DividerLine() = HorizontalDivider(Modifier.padding(horizontal = 18.dp), color = colors.outlineVariant)

@Composable
internal fun Page(title: String, back: () -> Unit, scroll: Boolean = true,
                  content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back, modifier = Modifier.semantics { contentDescription = "返回" }) {
                GlyphIcon(Glyph.BACK, tint = colors.onBackground)
            }
            Text(title, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.fillMaxWidth().weight(1f)
            .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
internal fun Primary(text: String, enabled: Boolean = true, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, shape = RoundedCornerShape(17.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(text, fontSize = 17.sp) }
}
