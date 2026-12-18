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
 * real ball draws it). Eyes are expression 17's raw rings, exactly
 * as GrokBotData serves them (no parallelizing: each eye keeps its
 * authored tilt) — the picker mark form, not the idle expression's
 * rim-hugging gaze.
 * Eye-ring data converted from nasawz/GrokBot (BSD-3-Clause; see
 * driver GrokBotData.java for the notice).
 */
private const val BALL_VIEWBOX = 259f
private const val BALL_INSET = 15f
private const val BALL_FACE_CENTER = 114.2705f

private val BallEyeRings: Array<FloatArray> = arrayOf(
    floatArrayOf(115.43f,87.59f,118.19f,88.24f,120.69f,89.59f,122.69f,91.59f,124.03f,94.09f,124.63f,96.87f,124.41f,99.70f,123.70f,102.45f,122.90f,105.18f,122.12f,107.92f,121.34f,110.65f,120.57f,113.39f,119.79f,116.13f,119.02f,118.87f,118.25f,121.61f,117.48f,124.35f,116.72f,127.09f,115.97f,129.83f,115.23f,132.58f,114.45f,135.32f,113.30f,137.91f,111.49f,140.09f,109.13f,141.65f,106.41f,142.48f,103.58f,142.56f,100.82f,141.91f,98.33f,140.54f,96.33f,138.53f,94.99f,136.03f,94.38f,133.26f,94.57f,130.43f,95.25f,127.67f,96.02f,124.93f,96.79f,122.19f,97.55f,119.45f,98.31f,116.70f,99.08f,113.96f,99.85f,111.22f,100.62f,108.49f,101.40f,105.75f,102.18f,103.01f,102.95f,100.27f,103.74f,97.54f,104.51f,94.80f,105.68f,92.21f,107.50f,90.04f,109.88f,88.50f,112.59f,87.67f),
    floatArrayOf(155.37f,78.64f,158.04f,79.15f,160.48f,80.37f,162.53f,82.16f,164.33f,84.22f,166.10f,86.30f,167.85f,88.40f,169.58f,90.51f,171.29f,92.64f,172.98f,94.78f,174.65f,96.94f,176.30f,99.12f,177.92f,101.32f,179.51f,103.54f,181.06f,105.79f,182.57f,108.07f,184.03f,110.37f,185.20f,112.83f,185.77f,115.50f,185.73f,118.23f,185.07f,120.87f,183.80f,123.28f,181.94f,125.26f,179.57f,126.60f,176.89f,127.03f,174.24f,126.43f,171.99f,124.92f,170.26f,122.80f,168.75f,120.53f,167.22f,118.27f,165.66f,116.03f,164.07f,113.81f,162.45f,111.60f,160.82f,109.41f,159.16f,107.25f,157.47f,105.10f,155.76f,102.97f,154.03f,100.85f,152.28f,98.76f,150.51f,96.68f,148.74f,94.60f,147.29f,92.29f,146.49f,89.69f,146.36f,86.97f,146.94f,84.31f,148.23f,81.91f,150.19f,80.02f,152.66f,78.89f),
)

/**
 * Shape eye parameters (face scale, eye-scale proportion, drawn/native
 * body size), mirroring driver FloatingUi; calibrated per shape so eye
 * proportions relative to the standard body match the control build.
 */
private fun ballEyeParams(shape: String): Triple<Float, Float, Float> = when (shape) {
    "rounded_square" -> Triple(1f, 1.095f, 210f / 228.44f)
    "hexagon" -> Triple(0.91f, 0.979f, 210f / 238.92f)
    else -> Triple(1f, 1f, 210f / 228.541f)
}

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

/** Sampled outline points of a standard shape centred in a w×h box. */
private fun ballOutlinePoints(shape: String, w: Float, h: Float): List<Offset> {
    val side = minOf(w, h)
    val s = side / BALL_VIEWBOX
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s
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

/**
 * Body + eyes: the standard shape drawn upright as itself — circle
 * a true circle, rounded_square an upright rounded square, hexagon
 * a symmetric rounded hexagon, single-colour fill, no thickness
 * extrusion and no whole-body tilt (layering those on a standard
 * outline only stretches it out of shape). The eyes are placed on
 * the same outline by the same formula and constants as the real
 * floating ball (driver EyeGeometry, at rest), so the preview mark
 * is the ball's own resting form, not a redrawn approximation.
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
    val fit = 0.92f
    val bodyPath = ballShapePath(shape, w * fit, h * fit).apply {
        transform(
            Matrix().apply { translate((w - w * fit) / 2, (h - h * fit) / 2) },
        )
    }
    if (outline) drawPath(bodyPath, body, style = Stroke(width = w * 0.16f))
    drawPath(bodyPath, body)
    if (body.luminance() > 0.8f) {
        drawPath(bodyPath, Color(0xFFD4D4D8), style = Stroke(width = 1.5f))
    }
    val clip = bodyPath
    val eyes = eyeOverride
        ?: if (body.luminance() > 0.45f) Color(0xFF171717) else Color(0xFFFFFDF7)
    val side = minOf(w, h) * fit
    val s = side / BALL_VIEWBOX
    fun tx(x: Float) = (w - side) / 2 + (x + BALL_INSET) * s
    fun ty(y: Float) = (h - side) / 2 + (y + BALL_INSET) * s
    // Same eye placement formula and constants as the real ball
    // (driver EyeGeometry.place, at rest: morph settled, gaze centred,
    // blink open, no jitter), computed in viewbox coordinates and
    // mapped to the canvas only at the end.
    val fc = BALL_FACE_CENTER
    val spanOutline = ballOutlinePoints(
        shape, BALL_VIEWBOX, BALL_VIEWBOX,
    ).map { p -> Offset(p.x - BALL_INSET, p.y - BALL_INSET) }
    val (faceScale, eyeScaleProp, bodyScale) = ballEyeParams(shape)
    val placed = placeBallEyes(
        BallEyeRings, fc, faceScale, eyeScaleProp, bodyScale, spanOutline,
    )
    clipPath(clip) {
        for (ring in placed) {
            val eyePath = Path()
            ring.forEachIndexed { i, p ->
                if (i == 0) eyePath.moveTo(tx(p.x), ty(p.y))
                else eyePath.lineTo(tx(p.x), ty(p.y))
            }
            eyePath.close()
            drawPath(eyePath, eyes)
        }
    }
}

/**
 * Head turn / gap / eye width-height calibration shared with driver
 * EyeGeometry (keep in step; fitted against the control build, see
 * docs/EYE-AUDIT.zh-CN.md).
 */
private val BALL_HEAD_TURN_DEG = floatArrayOf(12.612f, -10.055f, -4.395f)
private const val BALL_GAP = 1.18f
private const val BALL_EYE_WIDTH = 0.96f
private const val BALL_EYE_HEIGHT = 0.92f

/** Rotation matrix (row-major 3x3) from a rotation vector in degrees. */
private fun ballRotationFromVector(deg: FloatArray): FloatArray {
    val x = Math.toRadians(deg[0].toDouble())
    val y = Math.toRadians(deg[1].toDouble())
    val z = Math.toRadians(deg[2].toDouble())
    val angle = kotlin.math.sqrt(x * x + y * y + z * z)
    if (angle < 1e-9) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    val ux = x / angle; val uy = y / angle; val uz = z / angle
    val c = cos(angle); val sn = sin(angle); val t = 1 - c
    return floatArrayOf(
        (t * ux * ux + c).toFloat(), (t * ux * uy - sn * uz).toFloat(),
        (t * ux * uz + sn * uy).toFloat(),
        (t * ux * uy + sn * uz).toFloat(), (t * uy * uy + c).toFloat(),
        (t * uy * uz - sn * ux).toFloat(),
        (t * ux * uz - sn * uy).toFloat(), (t * uy * uz + sn * ux).toFloat(),
        (t * uz * uz + c).toFloat(),
    )
}

/** Horizontal span of a closed outline at height [y]; see EyeGeometry. */
private fun ballSpanAt(outline: List<Offset>, centreX: Float, y: Float): Pair<Float, Float> {
    var left = Float.NEGATIVE_INFINITY
    var right = Float.POSITIVE_INFINITY
    for (i in outline.indices) {
        val a = outline[i]
        val b = outline[(i + 1) % outline.size]
        if ((a.y <= y) == (b.y <= y)) continue
        val x = a.x + (b.x - a.x) * (y - a.y) / (b.y - a.y)
        if (x <= centreX) left = maxOf(left, x) else right = minOf(right, x)
    }
    return (if (left.isFinite()) left else centreX) to
        (if (right.isFinite()) right else centreX)
}

/**
 * Eye placement at rest, mirroring driver EyeGeometry.place with morph
 * settled (pulse 1), gaze centred, blink open, boost 1, no wink or
 * jitter: sphere projection of each eye centre through the head turn,
 * per-eye affine from the projection Jacobian, gap cap, then the span
 * constraint on sampled points. Viewbox coordinates in and out.
 */
private fun placeBallEyes(
    rings: Array<FloatArray>,
    fc: Float,
    faceScale: Float,
    eyeScaleProp: Float,
    bodyScale: Float,
    outline: List<Offset>,
): List<List<Offset>> {
    val fsx = faceScale * BALL_GAP
    val fsy = faceScale
    val nativeOutline = outline.map {
        Offset(fc + (it.x - fc) / bodyScale, fc + (it.y - fc) / bodyScale)
    }
    val top = nativeOutline.minOf { it.y }
    val bottom = nativeOutline.maxOf { it.y }
    val cens = rings.map { ring ->
        var sx = 0f
        var sy = 0f
        for (i in ring.indices step 2) {
            sx += ring[i]
            sy += ring[i + 1]
        }
        Offset(sx / 48f, sy / 48f)
    }
    val halfX = rings.mapIndexed { e, ring ->
        var m = 0f
        for (i in ring.indices step 2) {
            m = maxOf(m, kotlin.math.abs(ring[i] - cens[e].x))
        }
        m
    }
    val centreDist = kotlin.math.abs(cens[1].x - cens[0].x) * fsx
    val cap = if (halfX[0] + halfX[1] > 0.5f) {
        (centreDist / (halfX[0] + halfX[1])).coerceIn(0.35f, 4f)
    } else {
        4f
    }
    val base = minOf(eyeScaleProp.coerceIn(0.25f, 4f), cap)
    val widthScale = minOf(base * BALL_EYE_WIDTH, cap)
    val heightScale = base * BALL_EYE_HEIGHT
    val cr = ballRotationFromVector(BALL_HEAD_TURN_DEG)
    return rings.mapIndexed { e, ring ->
        val gn = cens[e].x
        val ti = cens[e].y
        val xr = (gn - fc) / fc
        val fr = (fc - ti) / fc
        var ia = kotlin.math.sqrt(maxOf(0f, 1f - xr * xr - fr * fr))
        if (ia == 0f) ia = 0.02f
        val li = cr[0] * xr + cr[1] * fr + cr[2] * ia
        val bl = cr[3] * xr + cr[4] * fr + cr[5] * ia
        val io = cr[6] * xr + cr[7] * fr + cr[8] * ia
        val wo = li * fc * fsx
        val sre = (fc - bl * fc * fsy).coerceIn(top + 2f, bottom - 2f)
        var uo = -fr * xr; var tl = 1f - fr * fr; var zi = -fr * ia
        val yo = kotlin.math.hypot(kotlin.math.hypot(uo, tl), zi)
        if (yo < 1e-6f) { uo = 0f; tl = 0f; zi = 1f } else {
            uo /= yo; tl /= yo; zi /= yo
        }
        val md = fr * zi - ia * tl
        val oc = ia * uo - xr * zi
        val yu = xr * tl - fr * uo
        val vm = cr[0] * uo + cr[1] * tl + cr[2] * zi
        val hme = cr[3] * uo + cr[4] * tl + cr[5] * zi
        val nre = cr[0] * md + cr[1] * oc + cr[2] * yu
        val ere = cr[3] * md + cr[4] * oc + cr[5] * yu
        val cre = md; val ha = -oc; val ci = uo; val ys = -tl
        var ku = cre * ys - ci * ha
        if (ku == 0f) ku = 1e-6f
        val ql = ys / ku; val gee = -ci / ku
        val bm = -ha / ku; val ire = cre / ku
        val km = nre * ql + vm * bm
        val fee = nre * gee + vm * ire
        val ree = -ere * ql - hme * bm
        val zee = -ere * gee - hme * ire
        val cScale = maxOf(kotlin.math.hypot(km, ree), 0.02f)
        val vre = maxOf(kotlin.math.hypot(fee, zee), 0.02f)
        val treIn = (io / 0.5f).coerceIn(0f, 1f)
        val tre = treIn * treIn * (3f - 2f * treIn)
        val vee = (cScale * widthScale).coerceIn(0.02f, 2.4f)
        val scaleY = (vre * heightScale).coerceIn(0.02f, 2.4f)
        val ume = 21f * scaleY + 2f
        val vl = sre.coerceIn(top + ume, bottom - ume)
        var lo = Float.NEGATIVE_INFINITY
        var hi = Float.POSITIVE_INFINITY
        for (i in 0 until 48 step 2) {
            val frp = (ring[i * 2] - gn) * vee
            val span = ballSpanAt(
                nativeOutline, fc, vl + (ring[i * 2 + 1] - ti) * scaleY,
            )
            lo = maxOf(lo, span.first - frp)
            hi = minOf(hi, span.second - frp)
        }
        val xre = fc + wo
        val lx = if (lo <= hi) xre.coerceIn(lo, hi) else (lo + hi) / 2f
        val dd = lx + (xre - lx) * (1f - tre)
        val frM = widthScale.coerceIn(0.02f, 2.4f)
        val iaM = heightScale.coerceIn(0.02f, 2.4f)
        val liM = km * frM; val blM = ree * frM
        val ioM = fee * iaM; val uoM = zee * iaM
        (0 until 48).map { i ->
            val dx = ring[i * 2] - gn
            val dy = ring[i * 2 + 1] - ti
            val px = dd + liM * dx + ioM * dy
            val py = vl + blM * dx + uoM * dy
            Offset(fc + (px - fc) * bodyScale, fc + (py - fc) * bodyScale)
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
