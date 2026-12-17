package com.dost.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ball appearance picker, Grok Bot selection-screen form (colour dots +
 * shape tiles + live preview), original palette/geometry. Selection is
 * persisted by the host and applied to the real floating ball; this file
 * only renders and reports picks.
 */

internal const val BALL_DEFAULT_COLOR = 0xFF0A0A0CL
internal const val BALL_DEFAULT_SHAPE = "circle"

/** 11 body colours. First is the default near-black. */
internal val BallColors: List<Pair<Long, Int>> = listOf(
    0xFF0A0A0CL to R.string.ui_ball_color_black,
    0xFFF5F2EAL to R.string.ui_ball_color_cream,
    0xFFF85149L to R.string.ui_ball_color_red,
    0xFFF0883EL to R.string.ui_ball_color_orange,
    0xFFD29922L to R.string.ui_ball_color_amber,
    0xFF3FB950L to R.string.ui_ball_color_green,
    0xFF39C5CFL to R.string.ui_ball_color_cyan,
    0xFF1F6FEBL to R.string.ui_ball_color_blue,
    0xFF8957E5L to R.string.ui_ball_color_purple,
    0xFFDB61A2L to R.string.ui_ball_color_pink,
    0xFF8B949EL to R.string.ui_ball_color_gray,
)

/** 8 shapes, keys shared with driver Prefs. */
internal val BallShapes: List<Pair<String, Int>> = listOf(
    "circle" to R.string.ui_ball_shape_circle,
    "flat" to R.string.ui_ball_shape_flat,
    "rounded_square" to R.string.ui_ball_shape_rounded_square,
    "capsule" to R.string.ui_ball_shape_capsule,
    "triangle" to R.string.ui_ball_shape_triangle,
    "hexagon" to R.string.ui_ball_shape_hexagon,
    "cloud" to R.string.ui_ball_shape_cloud,
    "teardrop" to R.string.ui_ball_shape_teardrop,
)

/** Shape silhouette inside a w×h box (original geometry). */
internal fun ballShapePath(shape: String, w: Float, h: Float): Path {
    val cx = w / 2
    val cy = h / 2
    return Path().apply {
        when (shape) {
            "flat" -> addOval(Rect(0f, h * 0.09f, w, h * 0.91f))
            "rounded_square" -> addRoundRect(
                RoundRect(Rect(0f, 0f, w, h), CornerRadius(w * 0.28f, h * 0.28f)),
            )
            "capsule" -> addRoundRect(
                RoundRect(
                    Rect(w * 0.19f, 0f, w * 0.81f, h),
                    CornerRadius(w * 0.31f, h * 0.32f),
                ),
            )
            "triangle" -> {
                val r = w * 0.14f
                moveTo(cx, r * 0.4f)
                quadraticTo(cx + r * 0.5f, 0f, cx + w * 0.30f, h * 0.52f)
                lineTo(w - r * 0.6f, h - r)
                quadraticTo(w, h, w - r * 1.4f, h)
                lineTo(r * 1.4f, h)
                quadraticTo(0f, h, r * 0.6f, h - r)
                lineTo(cx - w * 0.30f, h * 0.52f)
                quadraticTo(cx - r * 0.5f, 0f, cx, r * 0.4f)
                close()
            }
            "hexagon" -> {
                val pts = (0 until 6).map { i ->
                    val a = Math.PI / 3 * i - Math.PI / 2
                    Offset(cx + w / 2 * cos(a).toFloat(), cy + h / 2 * sin(a).toFloat())
                }
                val corner = w * 0.09f
                pts.forEachIndexed { i, cur ->
                    val prev = pts[(i + 5) % 6]
                    val next = pts[(i + 1) % 6]
                    fun toward(to: Offset): Offset {
                        val d = to - cur
                        val len = d.getDistance()
                        return if (len == 0f) cur else cur + d * (minOf(corner, len / 2) / len)
                    }
                    val a = toward(prev)
                    val b = toward(next)
                    if (i == 0) moveTo(a.x, a.y) else lineTo(a.x, a.y)
                    quadraticTo(cur.x, cur.y, b.x, b.y)
                }
                close()
            }
            "cloud" -> {
                addOval(Rect(cx - w * 0.50f, cy - h * 0.02f, cx - w * 0.02f, cy + h * 0.46f))
                addOval(Rect(cx - w * 0.32f, cy - h * 0.42f, cx + w * 0.26f, cy + h * 0.16f))
                addOval(Rect(cx + w * 0.04f, cy - h * 0.06f, cx + w * 0.50f, cy + h * 0.40f))
                addRoundRect(
                    RoundRect(
                        Rect(cx - w * 0.44f, cy + h * 0.03f, cx + w * 0.44f, cy + h * 0.36f),
                        CornerRadius(w * 0.17f, h * 0.17f),
                    ),
                )
            }
            "teardrop" -> {
                moveTo(cx, 0f)
                cubicTo(cx + w * 0.16f, h * 0.30f, w, cy + h * 0.02f, w, cy + h * 0.18f)
                cubicTo(w, h, cx + w * 0.22f, h, cx, h)
                cubicTo(cx - w * 0.22f, h, 0f, h, 0f, cy + h * 0.18f)
                cubicTo(0f, cy + h * 0.02f, cx - w * 0.16f, h * 0.30f, cx, 0f)
                close()
            }
            else -> addOval(Rect(0f, 0f, w, h))
        }
    }
}

/** Eyes sit lower where the silhouette narrows at the top. */
private fun eyeCenterY(shape: String): Float = when (shape) {
    "triangle" -> 0.62f
    "teardrop" -> 0.58f
    "cloud" -> 0.54f
    else -> 0.50f
}

/**
 * Live preview: body recolours/reshapes at once, with an overshoot
 * bounce on every pick (spring, low damping). Eyes invert by body
 * luminance so cream/amber stay readable.
 */
@Composable
internal fun BallPreview(colorArgb: Long, shape: String, modifier: Modifier = Modifier) {
    val body by animateColorAsState(Color(colorArgb), tween(200), label = "ball-body")
    val scale = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(colorArgb, shape) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        scale.snapTo(0.82f)
        scale.animateTo(
            1f,
            spring(dampingRatio = 0.32f, stiffness = Spring.StiffnessMedium),
        )
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(20.dp),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(132.dp)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value },
        ) {
            val path = ballShapePath(shape, size.width, size.height)
            drawPath(path, body)
            if (body.luminance() > 0.8f) {
                drawPath(path, Color(0xFF8B949E), style = Stroke(width = 1.5f))
            }
            val eyes = if (body.luminance() > 0.55f) Color(0xFF14161A) else Color(0xFFFFFDF7)
            val eyeW = size.width * 0.085f
            val eyeH = size.height * 0.20f
            val cy = size.height * eyeCenterY(shape)
            listOf(0.36f, 0.64f).forEach { fx ->
                drawRoundRect(
                    color = eyes,
                    topLeft = Offset(size.width * fx - eyeW / 2, cy - eyeH / 2),
                    size = Size(eyeW, eyeH),
                    cornerRadius = CornerRadius(eyeW / 2, eyeW / 2),
                )
            }
        }
    }
}

/** Colour dots + shape tiles + restore-default. */
@Composable
internal fun BallAppearancePicker(
    colorArgb: Long,
    shape: String,
    onColorChange: (Long) -> Unit,
    onShapeChange: (String) -> Unit,
    onReset: () -> Unit,
) {
    val body by animateColorAsState(Color(colorArgb), tween(200), label = "picker-body")
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PickerLabel(stringResource(R.string.ui_ball_color))
        BallColors.chunked(6).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (argb, nameRes) ->
                    ColorDot(
                        argb = argb,
                        name = stringResource(nameRes),
                        selected = argb == colorArgb,
                        modifier = Modifier.weight(1f),
                    ) { onColorChange(argb) }
                }
                repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        PickerLabel(stringResource(R.string.ui_ball_shape))
        BallShapes.chunked(4).forEach { row ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { (key, nameRes) ->
                    ShapeTile(
                        shape = key,
                        name = stringResource(nameRes),
                        body = body,
                        selected = key == shape,
                        modifier = Modifier.weight(1f),
                    ) { onShapeChange(key) }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = onReset,
                enabled = colorArgb != BALL_DEFAULT_COLOR || shape != BALL_DEFAULT_SHAPE,
            ) {
                Text(stringResource(R.string.ui_ball_restore_default))
            }
        }
    }
}

@Composable
private fun PickerLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 8.dp),
    )
}

/** Colour dot with a selection ring (ring + gap, not colour alone). */
@Composable
private fun ColorDot(
    argb: Long,
    name: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val ring by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        tween(200), label = "dot-ring",
    )
    Box(
        modifier
            .size(48.dp)
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics {
                contentDescription = name
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .border(2.dp, ring, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        CircleShape,
                    ),
            )
        }
    }
}

/** Shape tile: glyph in the current body colour + name below. */
@Composable
private fun ShapeTile(
    shape: String,
    name: String,
    body: Color,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val borderColor by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.outlineVariant,
        tween(200), label = "tile-border",
    )
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceContainerLow,
        tween(200), label = "tile-container",
    )
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .border(if (selected) 2.dp else 1.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics {
                contentDescription = name
                this.selected = selected
            }
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(36.dp)) {
            val path = ballShapePath(shape, size.width, size.height)
            drawPath(path, body)
            if (body.luminance() > 0.8f) {
                drawPath(path, Color(0xFF8B949E), style = Stroke(width = 1.5f))
            }
        }
        Text(
            name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

/** Settings destination for the picker (onboarding embeds the same parts). */
@Composable
internal fun BallAppearanceScreen(
    state: DostUiState,
    callbacks: DostCallbacks,
    onBack: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = ScreenPadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader(stringResource(R.string.ui_ball_image), onBack)
        BallPreview(state.ballColor, state.ballShape)
        BallAppearancePicker(
            colorArgb = state.ballColor,
            shape = state.ballShape,
            onColorChange = callbacks.onBallColorChange,
            onShapeChange = callbacks.onBallShapeChange,
            onReset = callbacks.onBallAppearanceReset,
        )
        PreferenceGroup {
            PreferenceRow(
                title = stringResource(R.string.ui_ball_custom),
                summary = stringResource(R.string.ui_ball_custom_desc),
                showChevron = true,
                onClick = callbacks.onPickBallImage,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_agent),
                summary = stringResource(R.string.ui_ball_agent_desc),
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
