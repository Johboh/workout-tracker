package dev.johboh.workouttracker.ui.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.data.lucky.Lucky
import dev.johboh.workouttracker.data.muscles.RecoveringMuscles
import dev.johboh.workouttracker.data.swap.SwapOptionDto
import dev.johboh.workouttracker.data.swap.SwapSuggestions
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.ui.muscles.BodyFigureImage
import dev.johboh.workouttracker.ui.muscles.RecoveringLine

/**
 * Swap exercise: the server's suggestions for doing something else instead of [SwapState.exercise].
 * Nothing is saved until one is picked; then it takes the exercise's place in this workout only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwapSheet(
    state: SwapState,
    onPick: (SwapOptionDto) -> Unit,
    onShowOthers: () -> Unit,
    onRetry: () -> Unit,
    onInfo: (String) -> Unit,
    onDismiss: () -> Unit,
    recovering: RecoveringMuscles = RecoveringMuscles.NONE,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp).testTag("swap_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Instead of ${state.exercise}", style = MaterialTheme.typography.titleLarge)
            if (state.doneSets > 0) {
                Text(
                    "The ${state.doneSets} ${if (state.doneSets == 1) "set" else "sets"} of it done so far are replaced.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            state.options.forEachIndexed { i, o -> Option(o, i, recovering, onPick, onInfo) }
            state.short?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.testTag("swap_short"))
            }
            state.error?.let { e ->
                Text(e, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("swap_error"))
                if (!state.exhausted) OutlinedButton(onClick = onRetry, modifier = Modifier.testTag("swap_retry")) { Text("Try again") }
            }
            when {
                state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("swap_loading"))
                state.error == null && !state.exhausted ->
                    OutlinedButton(onClick = onShowOthers, modifier = Modifier.fillMaxWidth().testTag("swap_others")) { Text("Show others") }
            }
        }
    }
}

/** One suggestion: name (opens its page: video, figure, instructions), why, how its sets were set, the sets, and its muscles. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Option(o: SwapOptionDto, index: Int, recovering: RecoveringMuscles, onPick: (SwapOptionDto) -> Unit, onInfo: (String) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier.fillMaxWidth().testTag("swap_option_$index"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { onInfo(o.exercise) }, contentPadding = PaddingValues(0.dp)) {
                        Text(o.exercise, style = MaterialTheme.typography.titleMedium)
                    }
                    if (o.familiar == Lucky.NEW || o.familiar == Lucky.DONE_BEFORE || o.alsoIn != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (o.familiar) {
                            Lucky.NEW -> SwapTag("New", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                            Lucky.DONE_BEFORE -> SwapTag("Not done lately", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        o.alsoIn?.let { SwapTag("also in $it", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) }
                    }
                    if (o.reason.isNotBlank()) {
                        Text(o.reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("swap_option_${index}_reason"))
                    }
                    RecoveringLine(recovering.of(o.exercise), Modifier.testTag("swap_option_${index}_recovering"))
                    if (o.plan.isNotBlank()) {
                        Text(o.plan, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Text(SwapSuggestions.setsSummary(o.sets), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("swap_option_${index}_sets"))
                }
                if (o.primaryMuscles.isNotEmpty() || o.secondaryMuscles.isNotEmpty()) {
                    BodyFigureImage(
                        o.primaryMuscles, o.secondaryMuscles, Muscles.STRENGTH,
                        "Muscles ${o.exercise} works",
                        Modifier.width(112.dp),
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onInfo(o.exercise) }, modifier = Modifier.testTag("swap_option_${index}_info")) {
                    Icon(Icons.Outlined.PlayCircle, null); Text(" Video")
                }
                Button(onClick = { onPick(o) }, modifier = Modifier.weight(1f).testTag("swap_option_${index}_pick")) { Text("Use this") }
            }
        }
    }
}

@Composable
internal fun SwapTag(text: String, container: Color, content: Color) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(8.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** Under a swapped exercise: what it is done instead of. Whether it stays is asked at Finish. */
@Composable
fun SwapLine(from: String, exerciseId: Long) {
    Text(
        "instead of $from",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.padding(horizontal = 16.dp).testTag("swapped_from_$exerciseId"),
    )
}
