package dev.johboh.workouttracker.ui.muscles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.stats.Readiness
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** "Chest and Triceps trained yesterday", with another day's after a dot. Empty when none is recovering. */
fun recoveringText(muscles: List<Readiness.Recovering>, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String =
    muscles.groupBy { ChronoUnit.DAYS.between(Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate(), today) }
        .map { (days, of) ->
            val names = of.map { it.muscle }
            val list = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
            "$list trained " + when {
                days <= 0 -> "today"
                days == 1L -> "yesterday"
                else -> "$days days ago"
            }
        }
        .joinToString(" · ")

/** Beside an exercise whose main muscles are still recovering: what was trained, and when. Nothing when they are ready. */
@Composable
fun RecoveringLine(muscles: List<Readiness.Recovering>, modifier: Modifier = Modifier) {
    if (muscles.isEmpty()) return
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(8.dp).background(if (dark) Color(0xFFFFB74D) else Color(0xFFD97700), CircleShape))
        Text(
            recoveringText(muscles),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
