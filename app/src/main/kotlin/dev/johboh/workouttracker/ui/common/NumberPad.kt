package dev.johboh.workouttracker.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.johboh.workouttracker.domain.plates.Plates
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The app's own number pad, docked at the bottom while a value is edited: big keys, steppers and
 * Next, so a set can be filled in with one hand between sets.
 */
@Composable
fun NumberPad(
    buffer: PadBuffer,
    title: String,
    onKey: (PadKey) -> Unit,
    onNext: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    /** Up to two lines under the value: the plates for a barbell, and its bar. */
    hint: PadHint? = null,
    /** After the unit when the number is for one hand or side: "per hand" makes "kg per hand". */
    per: String? = null,
) {
    Surface(
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().testTag("number_pad"),
    ) {
        Column(
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Text(
                        PadBuffer.display(buffer).ifEmpty { "–" } + "  " + Values.label(buffer.field) + (per?.let { " $it" } ?: ""),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("pad_value"),
                    )
                }
                TextButton(onClick = onDone, modifier = Modifier.testTag("pad_done")) { Text("Done") }
            }
            if (hint != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Always two lines, so the keys do not move while the hint changes with the value.
                    Text(
                        hint.text,
                        minLines = 2,
                        maxLines = 2,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f).testTag("pad_hint"),
                    )
                    BarChoice(hint.barKg, hint.usualKg, hint.onBar)
                }
            }
            val rows = listOf(listOf(7, 8, 9), listOf(4, 5, 6), listOf(1, 2, 3))
            val side = listOf<Pair<String, PadKey>>("−" to PadKey.Minus, "+" to PadKey.Plus)
            rows.forEachIndexed { i, digits ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    digits.forEach { d -> DigitKey("$d", { onKey(PadKey.Digit(d)) }, "pad_$d") }
                    when (i) {
                        0, 1 -> SideKey(side[i].first, { onKey(side[i].second) }, if (i == 0) "pad_minus" else "pad_plus")
                        else -> OutlinedButton(
                            onClick = { onKey(PadKey.Back) },
                            modifier = Modifier.weight(1f).height(52.dp).testTag("pad_back"),
                        ) { Icon(Icons.AutoMirrored.Outlined.Backspace, contentDescription = "Delete") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SeparatorKey(Values.padSeparator(buffer.field), { onKey(PadKey.Dot) })
                DigitKey("0", { onKey(PadKey.Digit(0)) }, "pad_0")
                DigitKey("C", { onKey(PadKey.Clear) }, "pad_clear")
                Button(onClick = onNext, modifier = Modifier.weight(1f).height(52.dp).testTag("pad_next")) { Text("Next") }
            }
        }
    }
}

@Composable
private fun RowScope.DigitKey(label: String, onClick: () -> Unit, tag: String) {
    FilledTonalButton(
        onClick = onClick,
        enabled = label.isNotEmpty(),
        modifier = Modifier.weight(1f).height(52.dp).testTag(tag),
    ) { Text(label, fontSize = 22.sp) }
}

/**
 * The bottom-left key: "." or ":" (see [Values.padSeparator]), larger and bolder than the digits,
 * since a lone dot at their size is a speck. Empty and disabled where the field has neither.
 */
@Composable
private fun RowScope.SeparatorKey(label: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        enabled = label.isNotEmpty(),
        modifier = Modifier.weight(1f).height(52.dp).testTag("pad_dot")
            .semantics { if (label.isNotEmpty()) contentDescription = if (label == ":") "Colon" else "Decimal point" },
    ) {
        Text(
            label,
            fontSize = 32.sp,
            fontWeight = FontWeight.Black,
            // A period sits on the baseline, low in the key; lift it toward the middle.
            modifier = if (label == ".") Modifier.offset(y = (-6).dp) else Modifier,
        )
    }
}

@Composable
private fun RowScope.SideKey(label: String, onClick: () -> Unit, tag: String) {
    OutlinedButton(onClick = onClick, modifier = Modifier.weight(1f).height(52.dp).testTag(tag)) {
        Text(label, fontSize = 22.sp)
    }
}

/** The plate helper's text and bar weight; [usualKg] is the exercise's usual bar; [onBar] changes the bar. */
data class PadHint(val text: String, val barKg: Double, val usualKg: Double, val onBar: (Double) -> Unit)

/**
 * The bar in use as a chip; tapping it offers the other bars, the usual one marked. [compact]
 * drops the extra touch margin above and below it, so it can sit tight under a name.
 */
@Composable
fun BarChoice(barKg: Double, usualKg: Double, onBar: (Double) -> Unit, tag: String = "pad_bar", compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (compact) {
            CompactChip("Bar ${Values.number(barKg)} kg", onClick = { open = true }, tag = tag)
        } else {
            AssistChip(
                onClick = { open = true },
                label = { Text("Bar ${Values.number(barKg)} kg") },
                modifier = Modifier.testTag(tag),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // The usual bar is offered even when it is not one of the common ones (set on the web page).
            (Plates.BARS_KG + usualKg + barKg).distinct().sorted().forEach { kg ->
                DropdownMenuItem(
                    text = { Text("${Values.number(kg)} kg" + if (kg == usualKg) " (usual)" else "") },
                    onClick = { onBar(kg); open = false },
                    leadingIcon = if (kg == barKg) ({ Icon(Icons.Filled.Check, null) }) else null,
                )
            }
        }
    }
}
