package uk.deprec.collatz421

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/** The path up to [step]. Axes span the whole run, so the picture does not rescale while it plays. */
@Composable
fun Graph(run: Run, step: Int, logScale: Boolean, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.tertiary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.semantics { contentDescription = "Graph of the values up to step $step of ${run.steps}" }) {
        val pad = 6.dp.toPx()
        val w = size.width - 2 * pad
        val h = size.height - 2 * pad
        val top = run.logs[run.peakStep(run.steps)]
        fun x(i: Int) = pad + if (run.steps == 0) w / 2 else w * i / run.steps
        fun y(i: Int): Float {
            val f = when {
                !logScale -> 2f.pow(run.logs[i] - top)
                top == 0f -> 0f
                else -> run.logs[i] / top
            }
            return pad + h * (1 - f)
        }
        for (k in 0..4) {
            val gy = pad + h * k / 4
            drawLine(grid, Offset(pad, gy), Offset(pad + w, gy), 1.dp.toPx())
        }
        val path = Path().apply { moveTo(x(0), y(0)) }
        val bucket = (run.steps / w.toInt().coerceAtLeast(1)).coerceAtLeast(1)
        if (bucket == 1) {
            for (i in 1..step) path.lineTo(x(i), y(i))
        } else { // more steps than pixels: draw each column's lowest and highest value
            var from = 0
            while (from <= step) {
                val to = minOf(from + bucket - 1, step)
                var lo = from
                var hi = from
                for (i in from..to) {
                    if (run.logs[i] < run.logs[lo]) lo = i
                    if (run.logs[i] > run.logs[hi]) hi = i
                }
                path.lineTo(x(minOf(lo, hi)), y(minOf(lo, hi)))
                path.lineTo(x(maxOf(lo, hi)), y(maxOf(lo, hi)))
                from = to + 1
            }
        }
        drawPath(path, line, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
        drawCircle(dot, 5.dp.toPx(), Offset(x(step), y(step)))
    }
}
