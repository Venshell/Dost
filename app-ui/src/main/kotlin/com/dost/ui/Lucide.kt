package com.dost.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Lucide icons (https://lucide.dev, ISC license), vendored as the
 * upstream 24x24 stroke path data — Lucide ships no official Compose
 * package and the community ports lag upstream renames, so the app
 * carries only the glyphs it uses, named as upstream names them.
 * Stroke width 2, round caps/joins, exactly as upstream renders.
 */
enum class LucideIcon(val pathData: List<String>) {
    House(
        listOf(
            "M15 21v-8a1 1 0 0 0-1-1h-4a1 1 0 0 0-1 1v8",
            "M3 10a2 2 0 0 1 .709-1.528l7-6a2 2 0 0 1 2.582 0l7 6A2 2 0 0 1 21 10v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
        ),
    ),
    History(
        listOf(
            "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8",
            "M3 3v5h5",
            "M12 7v5l4 2",
        ),
    ),
    SlidersHorizontal(
        listOf(
            "M21 4h-7", "M10 4H3",
            "M21 12h-9", "M8 12H3",
            "M21 20h-5", "M12 20H3",
            "M14 2v4", "M8 10v4", "M16 18v4",
        ),
    ),
    Check(listOf("M20 6 9 17l-5-5")),
    ChevronRight(listOf("m9 18 6-6-6-6")),
    ChevronLeft(listOf("m15 18-6-6 6-6")),
    Copy(
        listOf(
            "M8 8h12a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z",
            "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2",
        ),
    ),
    Square(listOf("M5 5h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z")),
    Pause(
        listOf(
            "M8 5v14",
            "M16 5v14",
        ),
    ),
    Play(listOf("M6 3v18l15-9z")),
}

/** One Lucide glyph at [size], stroked in [tint]. Decorative unless described. */
@Composable
fun Lucide(
    icon: LucideIcon,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    contentDescription: String? = null,
) {
    val paths = remember(icon) {
        icon.pathData.map { PathParser().parsePathString(it).toPath() }
    }
    Canvas(
        modifier
            .size(size)
            .then(
                if (contentDescription != null) {
                    Modifier.semantics { this.contentDescription = contentDescription }
                } else {
                    Modifier
                },
            ),
    ) {
        val scale = this.size.minDimension / 24f
        val offset = Offset(
            (this.size.width - 24f * scale) / 2f,
            (this.size.height - 24f * scale) / 2f,
        )
        withTransform({
            translate(offset.x, offset.y)
            scale(scale, scale, Offset.Zero)
        }) {
            paths.forEach { path ->
                drawPath(
                    path,
                    tint,
                    style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
        }
    }
}
