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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    0xFFFFFFFFL to R.string.ui_ball_color_cream,
    0xFF9C6B43L to R.string.ui_ball_color_brown,
    0xFFF43F4EL to R.string.ui_ball_color_red,
    0xFFF97316L to R.string.ui_ball_color_orange,
    0xFFF59E0BL to R.string.ui_ball_color_amber,
    0xFFFACC15L to R.string.ui_ball_color_yellow,
    0xFF059669L to R.string.ui_ball_color_green,
    0xFF14B8A6L to R.string.ui_ball_color_cyan,
    0xFF3B82F6L to R.string.ui_ball_color_blue,
    0xFF8B5CF6L to R.string.ui_ball_color_purple,
    0xFFEC4899L to R.string.ui_ball_color_pink,
    0xFF737373L to R.string.ui_ball_color_gray,
    0xFF0A0A0CL to R.string.ui_ball_color_black,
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
 * Default face: two short slanted pills whose gaze looks naturally
 * up and to the right (the slant carries the gaze; the eyes stay
 * centred-upper, not parked in the corner).
 */
private fun eyeCenterY(shape: String): Float = when (shape) {
    "triangle" -> 0.44f
    "teardrop" -> 0.42f
    "cloud" -> 0.40f
    else -> 0.38f
}

/** Organic tilt per shape, as recorded: glyphs lean, none sits upright. */
private fun shapeTilt(shape: String): Float = when (shape) {
    "flat", "capsule" -> -16f
    "rounded_square" -> 16f
    "triangle" -> 34f
    "hexagon" -> 14f
    "cloud" -> -8f
    "teardrop" -> 26f
    else -> 0f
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

/**
 * Preview of what the real ball shows right now, by priority:
 * custom image (while active) > agent art > built-in colour/shape.
 */
@Composable
internal fun BallEffectivePreview(state: DostUiState, modifier: Modifier = Modifier) {
    when {
        state.ballCustomActive && state.ballCustomImagePath.isNotEmpty() ->
            BallImagePreview(state.ballCustomImagePath, state.ballCustomImageVersion, modifier)
        state.ballAgentImagePath.isNotEmpty() ->
            BallImagePreview(state.ballAgentImagePath, state.ballAgentImageVersion, modifier)
        else -> BallPreview(state.ballColor, state.ballShape, modifier)
    }
}

/**
 * Real image preview: same circle crop and centre-crop as the floating
 * ball, animated images play. Decoded downsampled off the main thread;
 * a file that vanished or broke falls back to a plain disc.
 */
@Composable
internal fun BallImagePreview(path: String, version: Long, modifier: Modifier = Modifier) {
    val drawable by produceState<Drawable?>(null, path, version) {
        value = withContext(Dispatchers.IO) { decodeBallImage(path) }
    }
    DisposableEffect(drawable) {
        val animated = drawable as? AnimatedImageDrawable
        animated?.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        animated?.start()
        onDispose { animated?.stop() }
    }
    val scale = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(path, version) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        scale.snapTo(0.82f)
        scale.animateTo(1f, spring(dampingRatio = 0.32f, stiffness = Spring.StiffnessMedium))
    }
    Column(
        modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier
                .size(144.dp)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            val current = drawable
            if (current != null) {
                AndroidView(
                    factory = { context ->
                        ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                    },
                    update = { it.setImageDrawable(current) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Text(
            "Dost",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Downsampled decode (max ~512px); null when the file is unusable. */
private fun decodeBallImage(path: String): Drawable? = runCatching {
    ImageDecoder.decodeDrawable(ImageDecoder.createSource(File(path))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        var sample = 1
        while (info.size.width / (sample * 2) >= 512 &&
            info.size.height / (sample * 2) >= 512
        ) {
            sample *= 2
        }
        decoder.setTargetSampleSize(sample)
    }
}.getOrNull()

/** Body silhouette + eyes, shared by preview and shape-row glyphs. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBallGlyph(
    shape: String,
    body: Color,
    w: Float,
    h: Float,
    eyeOverride: Color? = null,
    outline: Boolean = false,
) {
    // Whole glyph leans; eyes counter-lean less, so the gaze reads
    // up-right against the body.
    withTransform({ rotate(shapeTilt(shape), Offset(w / 2, h / 2)) }) {
        val path = ballShapePath(shape, w, h)
        if (outline) drawPath(path, body, style = Stroke(width = w * 0.16f))
        drawPath(path, body)
        if (body.luminance() > 0.8f) {
            drawPath(path, Color(0xFFD4D4D8), style = Stroke(width = 1.5f))
        }
        val eyes = eyeOverride
            ?: if (body.luminance() > 0.45f) Color(0xFF171717) else Color(0xFFFFFDF7)
        val eyeW = w * 0.075f
        val eyeH = h * 0.14f
        val cy = h * eyeCenterY(shape)
        listOf(0.545f, 0.695f).forEach { fx ->
            val center = Offset(w * fx, cy)
            withTransform({ rotate(28f, center) }) {
                drawRoundRect(
                    color = eyes,
                    topLeft = Offset(center.x - eyeW / 2, center.y - eyeH / 2),
                    size = Size(eyeW, eyeH),
                    cornerRadius = CornerRadius(eyeW / 2, eyeW / 2),
                )
            }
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
    /** Custom image retained / currently the active source. */
    hasCustomImage: Boolean = false,
    customImageActive: Boolean = false,
    /** Agent art has been received. */
    hasAgentImage: Boolean = false,
    onUseCustomImage: () -> Unit = {},
    onRemoveCustomImage: () -> Unit = {},
) {
    val body by animateColorAsState(Color(colorArgb), tween(200), label = "picker-body")
    var tab by rememberSaveable { mutableStateOf("robot") }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TabPill(stringResource(R.string.ui_ball_tab_robot), tab == "robot") { tab = "robot" }
            TabPill(stringResource(R.string.ui_ball_tab_upload), tab == "upload") { tab = "upload" }
            Spacer(Modifier.weight(1f))
            if (colorArgb != BALL_DEFAULT_COLOR || shape != BALL_DEFAULT_SHAPE) {
                TextButton(onClick = onReset) {
                    Text(
                        stringResource(R.string.ui_ball_reset),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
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
            if (customImageActive || hasAgentImage) {
                // An image layer is showing; colour/shape dress the
                // default ball underneath it.
                Text(
                    stringResource(R.string.ui_ball_image_priority_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
                )
            }
        } else {
            // Priority: custom image > agent art > default ball.
            PreferenceRow(
                title = stringResource(R.string.ui_ball_custom),
                summary = stringResource(
                    when {
                        customImageActive -> R.string.ui_ball_custom_active_desc
                        hasCustomImage -> R.string.ui_ball_custom_saved_desc
                        else -> R.string.ui_ball_custom_desc
                    },
                ),
                showChevron = true,
                onClick = onPickBallImage,
            )
            if (hasCustomImage) {
                PreferenceDivider()
                if (customImageActive) {
                    PreferenceRow(
                        title = stringResource(R.string.ui_ball_custom_remove),
                        summary = stringResource(R.string.ui_ball_custom_remove_desc),
                        onClick = onRemoveCustomImage,
                    )
                } else {
                    PreferenceRow(
                        title = stringResource(R.string.ui_ball_custom_use),
                        summary = stringResource(R.string.ui_ball_custom_use_desc),
                        onClick = onUseCustomImage,
                    )
                }
            }
            PreferenceDivider()
            PreferenceRow(
                title = stringResource(R.string.ui_ball_agent),
                summary = stringResource(
                    when {
                        hasAgentImage && customImageActive ->
                            R.string.ui_ball_agent_waiting_desc
                        hasAgentImage -> R.string.ui_ball_agent_active_desc
                        else -> R.string.ui_ball_agent_desc
                    },
                ),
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
                .size(58.dp)
                .border(
                    2.dp,
                    if (selected) Color(argb) else Color.Transparent,
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(48.dp)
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
        if (selected) body else Color(0xFF595959),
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
            drawBallGlyph(
                shape, glyphColor, size.width, size.height,
                eyeOverride = if (selected) null else Color(0xFF3F3F3F),
                outline = selected,
            )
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
        BallEffectivePreview(state)
        BallAppearancePicker(
            colorArgb = state.ballColor,
            shape = state.ballShape,
            onColorChange = callbacks.onBallColorChange,
            onShapeChange = callbacks.onBallShapeChange,
            onReset = callbacks.onBallAppearanceReset,
            onPickBallImage = callbacks.onPickBallImage,
            hasCustomImage = state.ballCustomImagePath.isNotEmpty(),
            customImageActive = state.ballCustomActive,
            hasAgentImage = state.ballAgentImagePath.isNotEmpty(),
            onUseCustomImage = { callbacks.onBallCustomActiveChange(true) },
            onRemoveCustomImage = callbacks.onClearBallCustomImage,
        )
        Spacer(Modifier.height(16.dp))
    }
}
