package com.dost.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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

/**
 * Default face: eyes in the upper right, tilted, as in the Grok Bot
 * mark. Shapes that narrow at the top sit a little lower so the eyes
 * stay inside the silhouette.
 */
private fun eyeCenterY(shape: String): Float = when (shape) {
    "triangle" -> 0.46f
    "teardrop" -> 0.44f
    "cloud" -> 0.42f
    else -> 0.36f
}

/**
 * Live preview, Grok Bot form: large bare glyph on the page background
 * with the name centred under it (no card). Recolours/reshapes at once,
 * overshoot bounce on every pick. Eyes invert by body luminance.
 */
@Composable
internal fun BallPreview(
    colorArgb: Long,
    shape: String,
    modifier: Modifier = Modifier,
    name: String = "Dost",
) {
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
    Column(
        modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Canvas(
            Modifier
                .size(144.dp)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value },
        ) {
            drawBallGlyph(shape, body, size.width, size.height)
        }
        Text(
            name,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Body silhouette + eyes, shared by preview and shape-row glyphs. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBallGlyph(
    shape: String,
    body: Color,
    w: Float,
    h: Float,
) {
    val path = ballShapePath(shape, w, h)
    drawPath(path, body)
    if (body.luminance() > 0.8f) {
        drawPath(path, Color(0xFF8B949E), style = Stroke(width = 1.5f))
    }
    val eyes = if (body.luminance() > 0.55f) Color(0xFF14161A) else Color(0xFFFFFDF7)
    val eyeW = w * 0.085f
    val eyeH = h * 0.20f
    val cy = h * eyeCenterY(shape)
    listOf(0.55f, 0.77f).forEach { fx ->
        val center = Offset(w * fx, cy)
        withTransform({ rotate(20f, center) }) {
            drawRoundRect(
                color = eyes,
                topLeft = Offset(center.x - eyeW / 2, center.y - eyeH / 2),
                size = Size(eyeW, eyeH),
                cornerRadius = CornerRadius(eyeW / 2, eyeW / 2),
            )
        }
    }
}

/**
 * Appearance card, Grok Bot form: 机器人/上传 tabs + Reset in the card
 * header, then a horizontally scrolling colour-dot row and a
 * horizontally scrolling shape row (grey glyphs; the selected shape
 * takes the current colour plus an outline in that colour). The upload
 * tab holds the custom-image and agent-provided sources.
 */
@Composable
internal fun BallAppearancePicker(
    colorArgb: Long,
    shape: String,
    onColorChange: (Long) -> Unit,
    onShapeChange: (String) -> Unit,
    onReset: () -> Unit,
    onPickBallImage: () -> Unit = {},
) {
    val body by animateColorAsState(Color(colorArgb), tween(200), label = "picker-body")
    var tab by rememberSaveable { mutableStateOf("robot") }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                RoundedCornerShape(24.dp),
            ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabPill(stringResource(R.string.ui_ball_tab_robot), tab == "robot") { tab = "robot" }
            TabPill(stringResource(R.string.ui_ball_tab_upload), tab == "upload") { tab = "upload" }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = onReset,
                enabled = colorArgb != BALL_DEFAULT_COLOR || shape != BALL_DEFAULT_SHAPE,
            ) {
                Text(stringResource(R.string.ui_ball_reset))
            }
        }
        HorizontalDivider(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        )
        if (tab == "robot") {
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                BallColors.forEach { (argb, nameRes) ->
                    ColorDot(
                        argb = argb,
                        name = stringResource(nameRes),
                        selected = argb == colorArgb,
                    ) { onColorChange(argb) }
                }
            }
            HorizontalDivider(
                Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BallShapes.forEach { (key, nameRes) ->
                    ShapeGlyph(
                        shape = key,
                        name = stringResource(nameRes),
                        body = body,
                        selected = key == shape,
                    ) { onShapeChange(key) }
                }
            }
        } else {
            PreferenceRow(
                title = stringResource(R.string.ui_ball_custom),
                summary = stringResource(R.string.ui_ball_custom_desc),
                showChevron = true,
                onClick = onPickBallImage,
            )
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_agent),
                summary = stringResource(R.string.ui_ball_agent_desc),
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Segmented tab pill; selected gets a filled container, no outline. */
@Composable
private fun TabPill(text: String, selected: Boolean, onClick: () -> Unit) {
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        tween(200), label = "tab-pill",
    )
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(container)
            .clickable(role = Role.Tab) { onClick() }
            .semantics { this.selected = selected }
            .padding(horizontal = 18.dp, vertical = 9.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmall,
            color = if (selected) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Large colour dot; selected ring is the dot's own colour, with a gap. */
@Composable
private fun ColorDot(
    argb: Long,
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(56.dp)
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics {
                contentDescription = name
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(54.dp)
                .border(
                    2.dp,
                    if (selected) Color(argb) else Color.Transparent,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(44.dp)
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

/**
 * Shape glyph in the scrolling row: grey when unselected; selected
 * takes the current body colour, an outline in that colour, and a
 * slightly larger size. No tile, no label — the name is semantics only.
 */
@Composable
private fun ShapeGlyph(
    shape: String,
    name: String,
    body: Color,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val glyphColor by animateColorAsState(
        if (selected) body else Color(0xFF6E7681),
        tween(200), label = "shape-glyph",
    )
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 1.12f else 1f, tween(200), label = "shape-scale",
    )
    Box(
        Modifier
            .width(52.dp)
            .height(56.dp)
            .clickable(role = Role.RadioButton) { onClick() }
            .semantics {
                contentDescription = name
                this.selected = selected
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .size(44.dp)
                .graphicsLayer { scaleX = scale; scaleY = scale },
        ) {
            if (selected) {
                // Outline halo: same silhouette stroked wider behind the fill.
                drawPath(
                    ballShapePath(shape, size.width, size.height),
                    glyphColor,
                    style = Stroke(width = 7f),
                )
            }
            drawBallGlyph(shape, glyphColor, size.width, size.height)
        }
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
            onPickBallImage = callbacks.onPickBallImage,
        )
        Spacer(Modifier.height(16.dp))
    }
}
