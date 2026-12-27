package dev.johboh.workouttracker.ui.muscles

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.muscles.ReadinessView
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.stats.Readiness

/** The card's one line while closed: what to leave alone, and what has waited longest. */
fun readinessSummary(v: Readiness.View): String = listOfNotNull(
    v.recovering.takeIf { it.isNotEmpty() }?.let { "Recovering: ${it.joinToString(", ")}" },
    v.restedLong.takeIf { it.isNotEmpty() }?.let { long -> "Rested longest: ${long.take(3).joinToString(", ") { it.first }}" },
).joinToString(" · ").ifEmpty { "Nothing is recovering" }

/**
 * "Muscle readiness" on Home ([Readiness]): closed, one line; a tap opens the figure (strong
 * colour: worked in the last 2 days, light: 2 to 4 days ago or only helping) and the lists.
 */
@Composable
fun ReadinessCard(r: ReadinessView, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val v = r.view
    Card(modifier.fillMaxWidth().testTag("readiness")) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = if (open) "Close" else "Open") { open = !open }
                .padding(horizontal = 16.dp, vertical = 12.dp).testTag("readiness_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Muscle readiness", style = MaterialTheme.typography.titleSmall)
                if (!open) {
                    Text(
                        readinessSummary(v),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("readiness_summary"),
                    )
                }
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
        }
        AnimatedVisibility(open) {
            Column(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BodyFigureImage(
                    r.figure.primary, r.figure.secondary, r.figure.kind,
                    "Recovering: ${v.recovering.joinToString(", ").ifEmpty { "nothing" }}",
                    Modifier.widthIn(max = 260.dp).fillMaxWidth().align(Alignment.CenterHorizontally).testTag("readiness_figure"),
                )
                MuscleLegend(Muscles.STRENGTH, "Recovering", "Almost ready", Modifier.align(Alignment.CenterHorizontally))
                MuscleList("Recovering", "Worked in the last 2 days", v.recovering)
                MuscleList("Almost ready", "Worked 2 to 4 days ago, or only helped since", v.almostReady)
                MuscleList("Rested a week or more", null, v.restedLong.map { (m, days) -> "$m $days d" })
            }
        }
    }
}

@Composable
private fun MuscleList(title: String, note: String?, names: List<String>) {
    if (names.isEmpty()) return
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge)
        Text(names.joinToString(", "), style = MaterialTheme.typography.bodyMedium)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
