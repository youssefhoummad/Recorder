package app.recorder.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Live bars, newest on the right. Always drawn left to right, also in RTL languages. */
@Composable
fun LiveWaveform(history: List<Float>, maxBars: Int, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(96.dp)) {
        val gap = 4.dp.toPx()
        val barW = (size.width - gap * (maxBars - 1)) / maxBars
        val mid = size.height / 2
        val offset = maxBars - history.size
        for (i in 0 until maxBars) {
            val v = if (i < offset) 0f else history[i - offset]
            val h = (v * size.height).coerceAtLeast(barW)
            val x = i * (barW + gap)
            drawRoundRect(
                color = color.copy(alpha = if (i < offset) 0.18f else 0.35f + 0.65f * (i.toFloat() / maxBars)),
                topLeft = Offset(x, mid - h / 2), size = Size(barW, h), cornerRadius = CornerRadius(barW / 2),
            )
        }
    }
}

/** Static waveform with a played portion, bookmark ticks, tap and drag to seek. */
@Composable
fun ScrubWaveform(
    peaks: FloatArray,
    fraction: Float,
    bookmarkFractions: List<Float>,
    played: Color,
    remaining: Color,
    tick: Color,
    description: String,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seek by rememberUpdatedState(onSeek)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = description }) {
            Canvas(
                Modifier.fillMaxWidth().height(140.dp)
                    .pointerInput(Unit) { detectTapGestures { seek((it.x / size.width).coerceIn(0f, 1f)) } }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { seek((it.x / size.width).coerceIn(0f, 1f)) },
                            onDrag = { change, _ -> seek((change.position.x / size.width).coerceIn(0f, 1f)) },
                        )
                    },
            ) {
                val n = peaks.size.coerceAtLeast(1)
                val slot = size.width / n
                val barW = slot * 0.62f
                val mid = size.height / 2
                for (i in 0 until n) {
                    val v = if (peaks.isEmpty()) 0f else peaks[i]
                    val h = (v * size.height * 0.92f).coerceAtLeast(4.dp.toPx())
                    val x = i * slot + (slot - barW) / 2
                    val isPlayed = (i + 0.5f) / n <= fraction
                    drawRoundRect(
                        color = if (isPlayed) played else remaining,
                        topLeft = Offset(x, mid - h / 2), size = Size(barW, h), cornerRadius = CornerRadius(barW / 2),
                    )
                }
                bookmarkFractions.forEach { f ->
                    drawLine(tick, Offset(f * size.width, 0f), Offset(f * size.width, size.height), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
                }
                val px = fraction.coerceIn(0f, 1f) * size.width
                drawLine(played, Offset(px, 0f), Offset(px, size.height), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
}
