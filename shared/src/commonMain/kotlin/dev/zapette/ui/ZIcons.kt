package dev.zapette.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object ZIcons {
    val Live = icon("live") {
        roundRect(2.5f, 6.5f, 21.5f, 19.5f, 2f)
        moveTo(8f, 2.5f)
        lineTo(12f, 6.5f)
        lineTo(16f, 2.5f)
    }

    val Movies = icon("movies") {
        roundRect(3f, 3f, 21f, 21f, 2f)
        moveTo(7.5f, 3f)
        lineTo(7.5f, 21f)
        moveTo(16.5f, 3f)
        lineTo(16.5f, 21f)
        for (y in listOf(8f, 12f, 16f)) {
            moveTo(3f, y)
            lineTo(7.5f, y)
            moveTo(16.5f, y)
            lineTo(21f, y)
        }
    }

    val Series = icon("series") {
        roundRect(2.5f, 8.5f, 17.5f, 20.5f, 1.5f)
        moveTo(5.5f, 5.5f)
        lineTo(20.5f, 5.5f)
        lineTo(20.5f, 17f)
        moveTo(8.5f, 2.5f)
        lineTo(21.5f, 2.5f)
    }

    val Search = icon("search") {
        circle(10.5f, 10.5f, 6.5f)
        moveTo(15.5f, 15.5f)
        lineTo(21f, 21f)
    }

    val Back = icon("back") {
        moveTo(20f, 12f)
        lineTo(4f, 12f)
        moveTo(10.5f, 5.5f)
        lineTo(4f, 12f)
        lineTo(10.5f, 18.5f)
    }

    val Settings = icon("settings") {
        for ((y, knob) in listOf(6f to 8f, 12f to 16f, 18f to 11f)) {
            moveTo(3f, y)
            lineTo(21f, y)
            moveTo(knob, y - 2.5f)
            lineTo(knob, y + 2.5f)
        }
    }

    val Play = icon("play") {
        moveTo(7f, 4.5f)
        lineTo(19f, 12f)
        lineTo(7f, 19.5f)
        close()
    }

    val Pause = icon("pause") {
        moveTo(8f, 5f)
        lineTo(8f, 19f)
        moveTo(16f, 5f)
        lineTo(16f, 19f)
    }

    val SkipNext = icon("skip_next") {
        moveTo(5f, 5f)
        lineTo(15f, 12f)
        lineTo(5f, 19f)
        close()
        moveTo(19f, 5f)
        lineTo(19f, 19f)
    }

    val SkipPrevious = icon("skip_previous") {
        moveTo(19f, 5f)
        lineTo(9f, 12f)
        lineTo(19f, 19f)
        close()
        moveTo(5f, 5f)
        lineTo(5f, 19f)
    }

    val Fullscreen = icon("fullscreen") {
        moveTo(3f, 9f); lineTo(3f, 3f); lineTo(9f, 3f)
        moveTo(15f, 3f); lineTo(21f, 3f); lineTo(21f, 9f)
        moveTo(21f, 15f); lineTo(21f, 21f); lineTo(15f, 21f)
        moveTo(9f, 21f); lineTo(3f, 21f); lineTo(3f, 15f)
    }

    val FullscreenExit = icon("fullscreen_exit") {
        moveTo(3f, 9f); lineTo(9f, 9f); lineTo(9f, 3f)
        moveTo(15f, 3f); lineTo(15f, 9f); lineTo(21f, 9f)
        moveTo(21f, 15f); lineTo(15f, 15f); lineTo(15f, 21f)
        moveTo(9f, 21f); lineTo(9f, 15f); lineTo(3f, 15f)
    }

    val Audio = icon("audio") {
        moveTo(3f, 9.5f)
        lineTo(7f, 9.5f)
        lineTo(12f, 5f)
        lineTo(12f, 19f)
        lineTo(7f, 14.5f)
        lineTo(3f, 14.5f)
        close()
        moveTo(16f, 8.5f)
        quadTo(18.5f, 12f, 16f, 15.5f)
        moveTo(19f, 5.5f)
        quadTo(23.5f, 12f, 19f, 18.5f)
    }

    val Subtitles = icon("subtitles") {
        roundRect(2.5f, 4.5f, 21.5f, 19.5f, 2f)
        moveTo(6f, 12.5f); lineTo(11f, 12.5f)
        moveTo(13.5f, 12.5f); lineTo(18f, 12.5f)
        moveTo(6f, 16f); lineTo(14f, 16f)
        moveTo(16.5f, 16f); lineTo(18f, 16f)
    }

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
            .path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
            .build()

    private fun PathBuilder.roundRect(left: Float, top: Float, right: Float, bottom: Float, r: Float) {
        moveTo(left + r, top)
        lineTo(right - r, top)
        quadTo(right, top, right, top + r)
        lineTo(right, bottom - r)
        quadTo(right, bottom, right - r, bottom)
        lineTo(left + r, bottom)
        quadTo(left, bottom, left, bottom - r)
        lineTo(left, top + r)
        quadTo(left, top, left + r, top)
        close()
    }

    private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, dx1 = 2 * r, dy1 = 0f)
        arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, dx1 = -2 * r, dy1 = 0f)
        close()
    }
}
