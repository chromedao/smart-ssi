package xyz.chromedao.smartssi

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The app's own small signs, drawn on a square of 24. */
enum class Sign { PERSON, HANGER, SLIDERS, TRASH, UNDO, CHECK, CROSS, NOTHING, LOCK, PLUS, FIGURE, RING, DOTS, SEAL, BACK, MORE, HAND, PHONE, TALK, AWAY, DOOR, SHARE, BELL }

@Composable
fun Glyph(sign: Sign, color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) = Canvas(modifier.size(size)) {
    scale(this.size.width / 24, Offset.Zero) {
        val pen = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(vararg p: Float) = drawPath(Path().apply {
            moveTo(p[0], p[1])
            for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        }, color, style = pen)
        fun knob(x: Float, y: Float) = drawCircle(color, 2.6f, Offset(x, y))
        when (sign) {
            Sign.PERSON -> {
                drawCircle(color, 4.4f, Offset(12f, 7.5f), style = pen)
                drawArc(color, 180f, 180f, false, Offset(3.5f, 14.8f), Size(17f, 14f), style = pen)
            }
            Sign.HANGER -> {
                drawArc(color, 180f, 260f, false, Offset(9.2f, 3f), Size(5.6f, 5.6f), style = pen)
                line(12.4f, 8.6f, 12f, 11f, 21f, 17.2f, 20.2f, 19f, 3.8f, 19f, 3f, 17.2f, 12f, 11f)
            }
            Sign.SLIDERS -> {
                for (y in floatArrayOf(6f, 12f, 18f)) line(3f, y, 21f, y)
                knob(8f, 6f); knob(16f, 12f); knob(10f, 18f)
            }
            Sign.TRASH -> {
                line(4f, 6.5f, 20f, 6.5f)
                line(9f, 6.5f, 9.6f, 3.6f, 14.4f, 3.6f, 15f, 6.5f)
                line(6f, 6.5f, 7f, 20.5f, 17f, 20.5f, 18f, 6.5f)
                line(10.2f, 10.5f, 10.5f, 16.5f); line(13.8f, 10.5f, 13.5f, 16.5f)
            }
            Sign.UNDO -> {
                line(8.5f, 4f, 4f, 8.5f, 8.5f, 13f)
                drawPath(Path().apply { moveTo(4f, 8.5f); lineTo(14.5f, 8.5f); cubicTo(22f, 8.5f, 22f, 19.5f, 14.5f, 19.5f); lineTo(9f, 19.5f) }, color, style = pen)
            }
            Sign.CHECK -> line(4.5f, 12.8f, 9.6f, 18f, 19.5f, 6.5f)
            Sign.CROSS -> { line(5.5f, 5.5f, 18.5f, 18.5f); line(18.5f, 5.5f, 5.5f, 18.5f) }
            Sign.NOTHING -> { drawCircle(color, 8.8f, Offset(12f, 12f), style = pen); line(5.8f, 5.8f, 18.2f, 18.2f) }
            Sign.LOCK -> {
                drawRoundRect(color, Offset(5f, 10.5f), Size(14f, 10.5f), CornerRadius(2.5f))
                drawPath(Path().apply { moveTo(8f, 11f); lineTo(8f, 7.5f); cubicTo(8f, 1.8f, 16f, 1.8f, 16f, 7.5f); lineTo(16f, 11f) }, color, style = pen)
            }
            Sign.FIGURE -> {
                drawCircle(color, 2.6f, Offset(12f, 4f))
                drawRoundRect(color, Offset(8.2f, 7.6f), Size(7.6f, 8.2f), CornerRadius(2.6f))
                line(10.3f, 14f, 10.3f, 21.4f); line(13.7f, 14f, 13.7f, 21.4f)
            }
            Sign.RING -> { drawCircle(color, 9f, Offset(12f, 12f), style = pen); drawCircle(color, 4.6f, Offset(12f, 12f), style = pen) }
            Sign.DOTS -> for (x in floatArrayOf(5f, 12f, 19f)) drawCircle(color, 1.9f, Offset(x, 12f))
            Sign.SEAL -> {
                // A medal with eight soft corners, ticked.
                drawPath(Path().apply {
                    for (i in 0 until 96) {
                        val a = i / 96f * 2 * PI.toFloat()
                        val r = 9.7f + 0.85f * cos(a * 8)
                        if (i == 0) moveTo(12 + r, 12f) else lineTo(12 + r * cos(a), 12 + r * sin(a))
                    }
                    close()
                    fillType = PathFillType.EvenOdd
                    moveTo(7.1f, 12.4f); lineTo(8.6f, 10.9f); lineTo(10.9f, 13.2f); lineTo(15.5f, 8.2f); lineTo(17f, 9.6f); lineTo(10.95f, 16.2f)
                    close()
                }, color)
            }
            Sign.BACK -> line(15f, 4.5f, 7.5f, 12f, 15f, 19.5f)
            Sign.MORE -> line(9f, 4.5f, 16.5f, 12f, 9f, 19.5f)
            Sign.HAND -> {
                for ((i, top) in floatArrayOf(5.4f, 3.2f, 3.4f, 6f).withIndex()) (7.8f + i * 3.3f).let { line(it, top, it, 12f) }
                drawPath(Path().apply { moveTo(17.7f, 11f); lineTo(17.7f, 15f); cubicTo(17.7f, 19f, 15.6f, 21f, 12.4f, 21f); cubicTo(9.2f, 21f, 8f, 19.4f, 6.4f, 16.8f); lineTo(4.2f, 13.2f); cubicTo(3.6f, 11.6f, 5.2f, 11f, 6.2f, 12.2f); lineTo(7.8f, 14f); lineTo(7.8f, 11f) }, color, style = pen)
            }
            Sign.PHONE -> { drawRoundRect(color, Offset(6.5f, 2.5f), Size(11f, 19f), CornerRadius(2.8f), style = pen); line(10.6f, 18.4f, 13.4f, 18.4f) }
            Sign.TALK -> drawPath(Path().apply {
                moveTo(7f, 4f); lineTo(17f, 4f); cubicTo(22f, 4f, 22f, 17f, 17f, 17f); lineTo(11.5f, 17f); lineTo(7f, 21f); lineTo(7f, 17f); cubicTo(2f, 17f, 2f, 4f, 7f, 4f); close()
            }, color, style = pen)
            Sign.AWAY -> { line(6f, 18f, 18f, 6f); line(8.5f, 6f, 18f, 6f, 18f, 15.5f) }
            Sign.DOOR -> { line(13f, 4f, 5f, 4f, 5f, 20f, 13f, 20f); line(10f, 12f, 20.5f, 12f); line(16.5f, 8f, 20.5f, 12f, 16.5f, 16f) }
            Sign.SHARE -> { line(8.5f, 9.5f, 5.5f, 9.5f, 5.5f, 21f, 18.5f, 21f, 18.5f, 9.5f, 15.5f, 9.5f); line(12f, 14.5f, 12f, 3f); line(8.2f, 6.6f, 12f, 2.8f, 15.8f, 6.6f) }
            Sign.BELL -> {
                drawPath(Path().apply { moveTo(4f, 17f); cubicTo(6.4f, 14.6f, 5.6f, 11.6f, 6f, 9.4f); cubicTo(6.8f, 2f, 17.2f, 2f, 18f, 9.4f); cubicTo(18.4f, 11.6f, 17.6f, 14.6f, 20f, 17f); close() }, color, style = pen)
                drawArc(color, 20f, 140f, false, Offset(9.2f, 16.4f), Size(5.6f, 5f), style = pen)
            }
            Sign.PLUS -> { line(12f, 4f, 12f, 20f); line(4f, 12f, 20f, 12f) }
        }
    }
}
