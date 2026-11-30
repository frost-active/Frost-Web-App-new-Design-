package com.frostactive.aura.feature.habits

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.frostactive.aura.domain.habit.Habit
import com.frostactive.aura.domain.model.TimeOfDay
import com.frostactive.aura.ui.theme.Frost
import com.frostactive.aura.ui.theme.color
import kotlin.math.*

/** 24-hour dial (midnight at the top): every cue is a coloured dot; the quiet-hours arc and "now" hand give context. */
@Composable
fun DayDial(
    habits: List<Habit>, now: TimeOfDay, onHabitTap: (Habit) -> Unit, modifier: Modifier = Modifier,
    dnd: Pair<Double, Double> = 22.5 to 7.0,
) {
    val muted = Frost.colors.muted
    val gold = Frost.colors.gold
    val track = MaterialTheme.colorScheme.outlineVariant
    val live = habits.filter { it.enabled }
    val summary = "24 hour schedule with ${live.sumOf { it.times.size }} reminders"
    Box(modifier.fillMaxWidth().aspectRatio(1f).semantics { contentDescription = summary }, contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.fillMaxWidth().aspectRatio(1f).pointerInput(live) {
                detectTapGestures { tap ->
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val radius = size.width * 0.36f
                    var best: Pair<Habit, Float>? = null
                    live.forEachIndexed { row, h ->
                        h.times.forEach { t ->
                            val p = dotPosition(c, radius - row.coerceAtMost(5) * size.width * 0.028f, t)
                            val d = (p - tap).getDistance()
                            if (d < size.width * 0.06f && (best == null || d < best!!.second)) best = h to d
                        }
                    }
                    best?.let { onHabitTap(it.first) }
                }
            },
        ) {
            val c = Offset(size.width / 2, size.height / 2)
            val radius = size.minDimension * 0.36f
            val stroke = size.minDimension * 0.07f
            // quiet hours
            val startA = (dnd.first / 24 * 360 - 90).toFloat()
            val sweep = (((dnd.second - dnd.first) + 24) % 24 / 24 * 360).toFloat()
            drawArc(muted.copy(alpha = .16f), startA, sweep, false, Offset(c.x - radius, c.y - radius), Size(radius * 2, radius * 2), style = Stroke(stroke * 2.4f, cap = StrokeCap.Butt))
            drawCircle(track, radius, c, style = Stroke(1.5f))
            // hour ticks
            for (h in 0 until 24) {
                val a = Math.toRadians(h / 24.0 * 360 - 90)
                val major = h % 6 == 0
                val r1 = radius + stroke * (if (major) 2.1f else 1.7f); val r2 = radius + stroke * 1.35f
                drawLine(muted.copy(alpha = if (major) .8f else .35f), Offset(c.x + r1 * cos(a).toFloat(), c.y + r1 * sin(a).toFloat()), Offset(c.x + r2 * cos(a).toFloat(), c.y + r2 * sin(a).toFloat()), strokeWidth = if (major) 3f else 1.5f)
            }
            // cues
            live.forEachIndexed { row, h ->
                val r = radius - row.coerceAtMost(5) * size.minDimension * 0.028f
                h.times.forEach { t ->
                    val p = dotPosition(c, r, t)
                    drawCircle(h.kind.color().copy(alpha = .25f), stroke * 0.95f, p)
                    drawCircle(h.kind.color(), stroke * 0.5f, p)
                }
            }
            // now hand
            val na = Math.toRadians(now.asHours / 24 * 360 - 90)
            drawLine(gold, c, Offset(c.x + (radius * 0.86f) * cos(na).toFloat(), c.y + (radius * 0.86f) * sin(na).toFloat()), strokeWidth = 5f, cap = StrokeCap.Round)
            drawCircle(gold, 9f, c)
        }
    }
}

private fun dotPosition(c: Offset, r: Float, t: TimeOfDay): Offset {
    val a = Math.toRadians(t.asHours / 24 * 360 - 90)
    return Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
}
