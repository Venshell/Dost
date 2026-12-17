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
import androidx.compose.ui.graphics.drawscope.clipPath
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
 * Ball appearance picker (colour dots +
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

/** 3 shapes, keys shared with driver Prefs. */
internal val BallShapes: List<Pair<String, Int>> = listOf(
    "circle" to R.string.ui_ball_shape_circle,
    "rounded_square" to R.string.ui_ball_shape_rounded_square,
    "hexagon" to R.string.ui_ball_shape_hexagon,
)

/**
 * Pre-picker floating-ball geometry, mirrored exactly so the preview is
 * the ball itself, not a redrawn approximation: viewbox 259 with 15
 * inset, face centre 114.2705, body 210 across. Circle is the old
 * default blob row (radius 50%), square the squircle row (28%),
 * hexagon the hex row (face scale 0.91, true rounded polygon as the
 * real ball draws it). Eyes are the built-in ball's initial idle
 * expression rings (parallelized, as GrokBotData serves them): two
 * capsule eyes whose gaze looks naturally up and to the right.
 * Eye-ring data converted from nasawz/GrokBot (BSD-3-Clause; see
 * driver GrokBotData.java for the notice).
 */
private const val BALL_VIEWBOX = 259f
private const val BALL_INSET = 15f
private const val BALL_FACE_CENTER = 114.2705f

private val BallEyeRings: Array<FloatArray> = arrayOf(
    floatArrayOf(130.27f,46.01f,132.62f,46.21f,134.89f,46.82f,137.03f,47.83f,138.90f,49.27f,140.40f,51.07f,141.62f,53.10f,142.68f,55.20f,143.72f,57.33f,144.75f,59.46f,145.77f,61.58f,146.78f,63.72f,147.76f,65.86f,148.72f,68.02f,149.64f,70.19f,150.54f,72.37f,151.40f,74.57f,152.03f,76.84f,152.15f,79.19f,151.70f,81.51f,150.66f,83.62f,149.12f,85.40f,147.19f,86.73f,144.99f,87.58f,142.65f,87.90f,140.31f,87.69f,138.07f,86.98f,136.01f,85.82f,134.25f,84.25f,132.85f,82.36f,131.75f,80.27f,130.82f,78.11f,129.91f,75.92f,128.97f,73.75f,128.02f,71.60f,127.04f,69.44f,126.05f,67.31f,125.04f,65.17f,124.01f,63.04f,122.91f,60.96f,121.84f,58.85f,120.99f,56.66f,120.67f,54.33f,121.04f,52.00f,122.08f,49.89f,123.67f,48.16f,125.67f,46.94f,127.92f,46.23f),
    floatArrayOf(176.70f,37.04f,178.80f,37.56f,180.78f,38.46f,182.60f,39.64f,184.27f,41.02f,185.77f,42.59f,187.09f,44.32f,188.25f,46.15f,189.30f,48.05f,190.30f,49.98f,191.28f,51.91f,192.24f,53.87f,193.17f,55.83f,194.05f,57.82f,194.91f,59.81f,195.72f,61.82f,196.50f,63.85f,197.23f,65.89f,197.92f,67.95f,198.41f,70.06f,198.57f,72.24f,198.33f,74.38f,197.50f,76.38f,195.86f,77.76f,193.74f,78.11f,191.62f,77.68f,189.68f,76.71f,187.95f,75.39f,186.46f,73.82f,185.22f,72.05f,184.19f,70.12f,183.35f,68.13f,182.59f,66.10f,181.84f,64.05f,181.05f,62.03f,180.24f,60.02f,179.39f,58.02f,178.49f,56.04f,177.58f,54.07f,176.63f,52.11f,175.65f,50.18f,174.63f,48.26f,173.58f,46.36f,172.59f,44.42f,171.92f,42.36f,171.83f,40.20f,172.70f,38.24f,174.54f,37.14f),
)

/** Face scale per shape row (hexagon 0.91, others 1). */
private fun ballFaceScale(shape: String): Float = if (shape == "hexagon") 0.91f else 1f

/** Body silhouette in canvas coordinates for a w×h box. */
internal fun ballShapePath(shape: String, w: Float, h: Float): Path {
    val side = minOf(w, h)
    val s = side / BALL_VIEWBOX
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s
    fun ty(y: Float) = (h - side) / 2 + (y + BALL_INSET) * s
    val fc = BALL_FACE_CENTER
    val bw = 210f
    val left = fc - bw / 2
    val top = fc - bw / 2
    return Path().apply {
        when (shape) {
            "hexagon" -> {
                val pts = (0 until 6).map { i ->
                    val a = Math.PI / 3 * i - Math.PI / 2
                    Offset(
                        tx(fc + bw / 2 * cos(a).toFloat()),
                        ty(fc + bw / 2 * sin(a).toFloat()),
                    )
                }
                val corner = 18f * s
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
            else -> {
                val radiusFrac = if (shape == "rounded_square") 0.28f else 0.5f
                val r = bw * radiusFrac * s
                addRoundRect(
                    RoundRect(
                        Rect(tx(left), ty(top), tx(left + bw), ty(top + bw)),
                        CornerRadius(r, r),
                    ),
                )
            }
        }
    }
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

/**
 * Body + eyes exactly as the floating ball draws them at rest (gaze
 * centred, blink open): face correction, then sphere projection of
 * each eye ring, clipped by the body silhouette. Shared by the
 * preview and the shape-row glyphs.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBallGlyph(
    shape: String,
    body: Color,
    w: Float,
    h: Float,
    eyeOverride: Color? = null,
    outline: Boolean = false,
) {
    val path = ballShapePath(shape, w, h)
    if (outline) drawPath(path, body, style = Stroke(width = w * 0.16f))
    drawPath(path, body)
    if (body.luminance() > 0.8f) {
        drawPath(path, Color(0xFFD4D4D8), style = Stroke(width = 1.5f))
    }
    val eyes = eyeOverride
        ?: if (body.luminance() > 0.45f) Color(0xFF171717) else Color(0xFFFFFDF7)
    val side = minOf(w, h)
    val s = side / BALL_VIEWBOX
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s
    fun ty(y: Float) = (h - side) / 2 + (y + BALL_INSET) * s
    val fc = BALL_FACE_CENTER
    val faceScale = ballFaceScale(shape)
    val radius = 105f * faceScale
    clipPath(path) {
        for (ring in BallEyeRings) {
            // Face correction around the face centre.
            val corrected = FloatArray(ring.size)
            var cenX = 0f
            var cenY = 0f
            for (i in ring.indices step 2) {
                corrected[i] = fc + (ring[i] - fc) * faceScale
                corrected[i + 1] = fc + (ring[i + 1] - fc) * faceScale
                cenX += corrected[i]
                cenY += corrected[i + 1]
            }
            cenX /= 48f
            cenY /= 48f
            // Sphere projection at rest (turn 0, gaze centred).
            val baseLon = kotlin.math.asin(
                ((cenX - fc) / maxOf(radius, 1f)).coerceIn(-1f, 1f),
            )
            val projX = fc + radius * sin(baseLon)
            val projY = cenY
            val eyePath = Path()
            for (i in corrected.indices step 2) {
                val px = tx(projX + (corrected[i] - cenX))
                val py = ty(projY + (corrected[i + 1] - cenY))
                if (i == 0) eyePath.moveTo(px, py) else eyePath.lineTo(px, py)
            }
            eyePath.close()
            drawPath(eyePath, eyes)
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
