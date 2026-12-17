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
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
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
 * real ball draws it). Eyes are expression 17's rings (parallelized, as GrokBotData
 * serves them): two parallel capsules, centred-upper, right eye
 * higher, gaze naturally up and to the right — the picker mark
 * form, not the idle expression's rim-hugging gaze.
 * Eye-ring data converted from nasawz/GrokBot (BSD-3-Clause; see
 * driver GrokBotData.java for the notice).
 */
private const val BALL_VIEWBOX = 259f
private const val BALL_INSET = 15f
private const val BALL_FACE_CENTER = 114.2705f

private val BallEyeRings: Array<FloatArray> = arrayOf(
    floatArrayOf(102.79f,87.76f,105.56f,87.13f,108.39f,87.25f,111.07f,88.17f,113.37f,89.83f,115.13f,92.07f,116.17f,94.71f,116.74f,97.49f,117.21f,100.30f,117.71f,103.10f,118.21f,105.90f,118.72f,108.70f,119.22f,111.50f,119.72f,114.30f,120.23f,117.10f,120.74f,119.90f,121.26f,122.70f,121.79f,125.49f,122.33f,128.29f,122.83f,131.09f,122.93f,133.92f,122.26f,136.68f,120.82f,139.11f,118.74f,141.05f,116.23f,142.36f,113.46f,142.99f,110.62f,142.85f,107.95f,141.92f,105.64f,140.26f,103.88f,138.03f,102.81f,135.41f,102.22f,132.63f,101.71f,129.83f,101.20f,127.03f,100.68f,124.23f,100.16f,121.43f,99.65f,118.63f,99.14f,115.83f,98.64f,113.04f,98.14f,110.23f,97.64f,107.43f,97.13f,104.63f,96.64f,101.83f,96.13f,99.03f,96.05f,96.18f,96.74f,93.44f,98.20f,91.01f,100.27f,89.08f),
    floatArrayOf(166.91f,76.18f,169.09f,77.81f,170.75f,79.98f,171.80f,82.49f,172.52f,85.13f,173.20f,87.77f,173.85f,90.43f,174.48f,93.08f,175.09f,95.74f,175.67f,98.41f,176.22f,101.08f,176.75f,103.77f,177.24f,106.45f,177.70f,109.14f,178.11f,111.85f,178.46f,114.56f,178.77f,117.26f,178.74f,119.99f,178.08f,122.64f,176.85f,125.07f,175.10f,127.16f,172.90f,128.77f,170.36f,129.73f,167.65f,129.90f,165.05f,129.11f,162.93f,127.41f,161.57f,125.07f,160.94f,122.40f,160.58f,119.70f,160.20f,117.00f,159.78f,114.30f,159.32f,111.61f,158.83f,108.91f,158.33f,106.23f,157.78f,103.56f,157.20f,100.89f,156.60f,98.22f,155.97f,95.56f,155.32f,92.92f,154.64f,90.27f,153.96f,87.62f,153.67f,84.91f,154.09f,82.23f,155.16f,79.72f,156.85f,77.59f,159.06f,75.99f,161.65f,75.15f,164.37f,75.22f),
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

/** Sampled outline points of a shape centred in a w×h box, shifted by dx. */
private fun ballOutlinePoints(shape: String, w: Float, h: Float, dx: Float): List<Offset> {
    val side = minOf(w, h)
    val s = side / BALL_VIEWBOX
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s + dx
    fun ty(y: Float) = (h - side) / 2 + (y + BALL_INSET) * s
    val fc = BALL_FACE_CENTER
    val bw = 210f
    val pts = mutableListOf<Offset>()
    when (shape) {
        "hexagon" -> {
            val verts = (0 until 6).map { i ->
                val a = Math.PI / 3 * i - Math.PI / 2
                Offset(tx(fc + bw / 2 * cos(a).toFloat()), ty(fc + bw / 2 * sin(a).toFloat()))
            }
            val corner = 18f * s
            verts.forEachIndexed { i, cur ->
                val prev = verts[(i + 5) % 6]
                val next = verts[(i + 1) % 6]
                fun toward(to: Offset): Offset {
                    val d = to - cur
                    val len = d.getDistance()
                    return if (len == 0f) cur else cur + d * (minOf(corner, len / 2) / len)
                }
                val a = toward(prev)
                val b = toward(next)
                for (k in 0..8) {
                    val t = k / 8f
                    val u = 1 - t
                    pts += Offset(
                        u * u * a.x + 2 * u * t * cur.x + t * t * b.x,
                        u * u * a.y + 2 * u * t * cur.y + t * t * b.y,
                    )
                }
            }
        }
        else -> {
            val radiusFrac = if (shape == "rounded_square") 0.28f else 0.5f
            val cr = bw * radiusFrac
            val r = bw / 2
            val corners = listOf(
                Triple(fc + r - cr, fc - r + cr, -90.0),
                Triple(fc + r - cr, fc + r - cr, 0.0),
                Triple(fc - r + cr, fc + r - cr, 90.0),
                Triple(fc - r + cr, fc - r + cr, 180.0),
            )
            for ((ccx, ccy, start) in corners) {
                for (k in 0..24) {
                    val a = Math.toRadians(start + 90.0 * k / 24)
                    pts += Offset(
                        tx(ccx + cr * cos(a).toFloat()),
                        ty(ccy + cr * sin(a).toFloat()),
                    )
                }
            }
        }
    }
    return pts
}

/** Convex hull (monotone chain) as a closed path. */
private fun hullPath(points: List<Offset>): Path {
    val pts = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
    fun cross(o: Offset, a: Offset, b: Offset) =
        (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    val lower = mutableListOf<Offset>()
    for (p in pts) {
        while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), p) <= 0) {
            lower.removeAt(lower.lastIndex)
        }
        lower += p
    }
    val upper = mutableListOf<Offset>()
    for (p in pts.asReversed()) {
        while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), p) <= 0) {
            upper.removeAt(upper.lastIndex)
        }
        upper += p
    }
    val hull = lower.dropLast(1) + upper.dropLast(1)
    return Path().apply {
        hull.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
        close()
    }
}

/**
 * Body + eyes, reference-engine form: a single flat silhouette path —
 * tilt and thickness baked into the outline itself, single-colour
 * fill, no side shading, no outline line. The front face
 * (circle / square / hexagon) is offset right by half the thickness
 * (16% of the body diameter), silhouette is the convex hull of
 * front+back outlines, whole body tilts -15.8° (measured background
 * angle on the reference screenshots); the eyes are drawn
 * independently on the front face (axis 27.7° from vertical,
 * centred-upper) and can move freely (gaze/blink) without the
 * background following. Same geometry as the real floating ball.
 * Shared by the preview and the shape-row glyphs.
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBallGlyph(
    shape: String,
    body: Color,
    w: Float,
    h: Float,
    eyeOverride: Color? = null,
    outline: Boolean = false,
) {
    val tilt = -15.8f
    val fit = 0.90f
    val sidePx = minOf(w, h) * fit
    val thick = 0.16f * 210f * (sidePx / BALL_VIEWBOX)
    fun shiftedPath(dx: Float) = ballShapePath(shape, w * fit, h * fit).apply {
        transform(
            Matrix().apply { translate((w - w * fit) / 2 + dx, (h - h * fit) / 2) },
        )
    }
    val front = shiftedPath(thick / 2)
    val silhouette = hullPath(
        ballOutlinePoints(shape, w * fit, h * fit, (w - w * fit) / 2 + thick / 2) +
            ballOutlinePoints(shape, w * fit, h * fit, (w - w * fit) / 2 - thick / 2),
    )
    withTransform({ rotate(tilt, Offset(w / 2, h / 2)) }) {
        if (outline) drawPath(silhouette, body, style = Stroke(width = w * 0.16f))
        drawPath(silhouette, body)
        if (body.luminance() > 0.8f) {
            drawPath(silhouette, Color(0xFFD4D4D8), style = Stroke(width = 1.5f))
        }
    }
    val clip = Path().apply {
        addPath(front)
        transform(
            Matrix().apply {
                translate(w / 2, h / 2)
                rotateZ(tilt)
                translate(-w / 2, -h / 2)
            },
        )
    }
    val eyes = eyeOverride
        ?: if (body.luminance() > 0.45f) Color(0xFF171717) else Color(0xFFFFFDF7)
    val side = minOf(w, h) * fit
    val s = side / BALL_VIEWBOX
    // Eyes sit on the front face: its centre is shifted right by
    // half the thickness, then carried by the body tilt.
    val tiltRad = Math.toRadians(tilt.toDouble())
    val frontDx = thick / 2 * cos(tiltRad).toFloat()
    val frontDy = thick / 2 * sin(tiltRad).toFloat()
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s + frontDx
    fun ty(y: Float) = (h - side) / 2 + (y + BALL_INSET) * s + frontDy
    val fc = BALL_FACE_CENTER
    val faceScale = ballFaceScale(shape)
    val radius = 105f * faceScale
    // Sphere projection with a slight turn back toward centre and a
    // small lift; each eye then rotates about its own centre.
    // -17.2 degrees is calibrated so the rendered capsule axis
    // measures the reference 27.7 degrees from vertical (the ring
    // data itself already carries part of the lean).
    val turn = -0.05f
    val lift = -12f
    val eyeRot = Math.toRadians(-17.2)
    val erCos = cos(eyeRot).toFloat()
    val erSin = sin(eyeRot).toFloat()
    clipPath(clip) {
        for (ring in BallEyeRings) {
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
            val baseLon = kotlin.math.asin(
                ((cenX - fc) / maxOf(radius, 1f)).coerceIn(-1f, 1f),
            )
            val lon = baseLon + turn
            val perspective = maxOf(cos(lon), 0.02f) /
                maxOf(cos(baseLon), 0.02f)
            val projX = fc + radius * sin(lon)
            val projY = cenY + lift
            val scaleX = perspective.coerceIn(0.02f, 2.4f)
            val eyePath = Path()
            for (i in corrected.indices step 2) {
                val ox = (corrected[i] - cenX) * scaleX
                val oy = corrected[i + 1] - cenY
                val px = tx(projX + ox * erCos - oy * erSin)
                val py = ty(projY + ox * erSin + oy * erCos)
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
