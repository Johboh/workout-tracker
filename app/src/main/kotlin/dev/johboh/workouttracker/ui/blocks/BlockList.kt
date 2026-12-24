package dev.johboh.workouttracker.ui.blocks

import androidx.compose.ui.layout.layout
import android.os.SystemClock
import dev.johboh.workouttracker.ui.common.BarChoice
import dev.johboh.workouttracker.ui.common.BarState
import dev.johboh.workouttracker.ui.common.SetupChoice
import dev.johboh.workouttracker.ui.common.setupTag
import dev.johboh.workouttracker.domain.model.Setup
import dev.johboh.workouttracker.ui.common.HowLoggedLine
import dev.johboh.workouttracker.ui.common.PlateHint
import dev.johboh.workouttracker.ui.common.barState
import dev.johboh.workouttracker.ui.common.howLogged
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.outlined.Info
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SBlock
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.SSet
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.time.EmomMath
import dev.johboh.workouttracker.ui.common.Values

/** The cell the number pad is editing. */
data class PadTarget(val setId: Long, val field: Field)

/** What the user can do on the blocks. The template editor and the active workout implement it. */
interface BlockActions {
    fun onCell(setId: Long, field: Field)
    fun onSetMenu(setId: Long)
    fun onExerciseMenu(exerciseId: Long)
    fun onBlockMenu(blockId: Long)
    fun onAddSet(exerciseId: Long)
    fun onAddWarmup(exerciseId: Long)
    /** Show the exercise's empty rpm, /500m and kcal cells. */
    fun onShowAllFields(exerciseId: Long) {}
    fun onSelectRound(blockId: Long, round: Int)
    fun onSelectInterval(blockId: Long, interval: Int) {}
    fun onAddRound(blockId: Long)
    /** Circuit or EMOM: a set's values into its exercise's other rounds; [after]: only later ones. */
    fun onCopyToRounds(setId: Long, after: Boolean) {}
    fun onTick(setId: Long) {}
    /** A double tap on the workout's last unticked set: tick it and finish, as the Finish button. */
    fun onFinishTap(setId: Long) {}
    /** The ▶ on a set logged by time: hold it with a timer. */
    fun onStartHold(setId: Long) {}
    fun onExerciseTitle(exerciseId: Long) = onExerciseMenu(exerciseId)
    /** The (i) next to an exercise: the same info screen as "About this exercise" in its menu. */
    fun onInfo(exerciseName: String) {}
    /** An exercise's setup ([Setup], e.g. the bench notch) set, or cleared with null. */
    fun onSetup(exerciseId: Long, key: String, value: Int?) {}
}

/** Extra per-block and per-exercise content from the caller: last time, PR badges, the EMOM timer. */
class BlockExtras(
    val blockHeader: @Composable (SBlock) -> Unit = {},
    val exerciseFooter: @Composable (SExercise) -> Unit = {},
    /** Under an exercise's name: what it was swapped in for. */
    val exerciseHeader: @Composable (SExercise) -> Unit = {},
    /** Whether a set is a personal record; marked under its number, so the row keeps its layout. */
    val isRecord: (SSet) -> Boolean = { false },
    /** The workout's only set not yet done, if just one is left: a double tap on it finishes. */
    val lastPending: Long? = null,
    /** Sets with a ▶ to hold them with a timer (not done, logged by time, in a live workout). */
    val holdable: Set<Long> = emptySet(),
)

/**
 * The blocks of a session as list items. [live]: the active workout (tick buttons, every input
 * field); otherwise the template editor (planned fields only).
 */
fun LazyListScope.blockItems(
    session: Session,
    live: Boolean,
    target: PadTarget?,
    actions: BlockActions,
    extras: BlockExtras = BlockExtras(),
) {
    session.blocks.forEach { block ->
        item(key = "block_${block.id}") {
            // Every set ticked: the card turns slightly green, so finished exercises stand out.
            val complete = live && block.exercises.isNotEmpty() && block.exercises.all { e -> e.sets.isNotEmpty() && e.sets.all { it.done } }
            val base = MaterialTheme.colorScheme.surfaceContainerLow
            val dark = base.luminance() < 0.5f
            val container by animateColorAsState(
                if (complete) doneGreen(dark).copy(alpha = if (dark) 0.14f else 0.10f).compositeOver(base) else base,
                label = "block_complete",
            )
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { if (complete) stateDescription = "All sets done" }
                    .testTag("block_${block.id}"),
                colors = CardDefaults.cardColors(containerColor = container),
            ) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    when (block.type) {
                        BlockType.Exercise -> ExerciseBlock(block, live, target, actions, extras)
                        BlockType.Circuit -> RoundBlock(block, live, target, actions, extras)
                        BlockType.Emom -> EmomBlock(block, live, target, actions, extras)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExerciseBlock(block: SBlock, live: Boolean, target: PadTarget?, actions: BlockActions, extras: BlockExtras) {
    val ex = block.exercises.first()
    ExerciseTitle(ex, actions, menu = { actions.onBlockMenu(block.id) })
    val fields = Values.inputFields(ex, live)
    // In a workout, an exercise loaded on a bar shows its bar (one for all its sets) and, under
    // each set, what to do to the bar from the set before.
    val bar = if (live && Field.Weight in fields) barState(ex.name) else null
    SetupChips(ex, bar, actions)
    // Under the chips, which sit tight under the name.
    ex.note?.let { Note(it) }
    extras.exerciseHeader(ex)
    extras.blockHeader(block)
    val plates = bar?.let { PlateHint.changes(ex.sets.map { s -> s.values.weight }, it.kg) }
    var working = 0
    ex.sets.forEachIndexed { i, set ->
        val label = if (set.warmup) "W" else "${++working}"
        SetRow(label, set, fields, live, target, actions, extras, roundSet = false, plates = plates?.get(i))
    }
    extras.exerciseFooter(ex)
    Row(Modifier.padding(horizontal = 8.dp)) {
        TextButton(onClick = { actions.onAddSet(ex.id) }, modifier = Modifier.testTag("add_set_${ex.id}")) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" Set")
        }
        TextButton(onClick = { actions.onAddWarmup(ex.id) }, modifier = Modifier.testTag("add_warmup_${ex.id}")) {
            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" Warm-up")
        }
        if (live) Values.hiddenLabel(ex)?.let { fields ->
            TextButton(onClick = { actions.onShowAllFields(ex.id) }, modifier = Modifier.testTag("show_fields_${ex.id}")) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(" $fields", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun RoundBlock(block: SBlock, live: Boolean, target: PadTarget?, actions: BlockActions, extras: BlockExtras) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val every = block.intervalSec?.let { " · every ${Values.duration(it)}" } ?: ""
        Text(
            "${Values.blockLabel(block.type)} · ${block.rounds} ${if (block.rounds == 1) "round" else "rounds"}$every",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { actions.onBlockMenu(block.id) }, modifier = Modifier.testTag("block_menu_${block.id}")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Block actions")
        }
    }
    extras.blockHeader(block)
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (r in 0 until block.rounds) {
            val done = live && block.exercises.all { it.sets.getOrNull(r)?.done == true }
            FilterChip(
                selected = r == block.selectedRound,
                onClick = { actions.onSelectRound(block.id, r) },
                label = { Text("${r + 1}") },
                leadingIcon = if (done) ({ Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }) else null,
                modifier = Modifier.testTag("round_${block.id}_$r"),
            )
        }
        AssistChip(
            onClick = { actions.onAddRound(block.id) },
            label = { Text("Round") },
            leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) },
            modifier = Modifier.testTag("add_round_${block.id}"),
        )
    }
    block.exercises.forEach { ex ->
        val set = ex.sets.getOrNull(block.selectedRound) ?: return@forEach
        RoundExerciseTitle(ex, actions, Modifier.padding(top = 4.dp))
        SetupChips(ex, bar = null, actions)
        extras.exerciseHeader(ex)
        ex.note?.let { Note(it) }
        SetRow("${block.selectedRound + 1}", set, Values.inputFields(ex, live), live, target, actions, extras, roundSet = true)
        CopyChip(block, ex, block.selectedRound, live, actions)
        extras.exerciseFooter(ex)
    }
}

/**
 * An EMOM, interval by interval: with two exercises the chips read 1 2 1 2 …, each one the
 * exercise of that interval, and the running timer moves the selection on as each interval starts.
 */
@Composable
private fun EmomBlock(block: SBlock, live: Boolean, target: PadTarget?, actions: BlockActions, extras: BlockExtras) {
    val count = EmomMath.intervalCount(block)
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "EMOM · every ${Values.duration((EmomMath.intervalMs(block) / 1000).toInt())} · ${Values.emomLength(block, count)}",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).testTag("emom_title_${block.id}"),
        )
        IconButton(onClick = { actions.onBlockMenu(block.id) }, modifier = Modifier.testTag("block_menu_${block.id}")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Block actions")
        }
    }
    extras.blockHeader(block)
    val selected = block.selectedInterval.coerceIn(0, (count - 1).coerceAtLeast(0))
    val row = rememberLazyListState()
    // Keep the shown interval's chip in view as the timer moves it along.
    LaunchedEffect(block.id, selected) {
        val info = row.layoutInfo
        val chip = info.visibleItemsInfo.firstOrNull { it.index == selected }
        if (chip == null || chip.offset < info.viewportStartOffset || chip.offset + chip.size > info.viewportEndOffset) {
            row.animateScrollToItem((selected - 1).coerceAtLeast(0))
        }
    }
    LazyRow(
        state = row,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(count) { k ->
            val (e, r) = EmomMath.slot(block, k)
            val done = live && block.exercises[e].sets.getOrNull(r)?.done == true
            FilterChip(
                selected = k == selected,
                onClick = { actions.onSelectInterval(block.id, k) },
                label = { Text("${k + 1}") },
                leadingIcon = if (done) ({ Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }) else null,
                modifier = Modifier.testTag("interval_${block.id}_$k"),
            )
        }
        item {
            // Adds one interval per exercise, so the order keeps going 1 2 1 2.
            AssistChip(
                onClick = { actions.onAddRound(block.id) },
                label = { Text(Values.emomLength(block, block.exercises.size)) },
                leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) },
                modifier = Modifier.testTag("add_round_${block.id}"),
            )
        }
    }
    if (count == 0) return
    val (e, r) = EmomMath.slot(block, selected)
    val ex = block.exercises[e]
    val set = ex.sets.getOrNull(r) ?: return
    Text(
        "${Values.intervalWord(block).replaceFirstChar { it.uppercase() }} ${selected + 1} of $count",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp).testTag("emom_shown_${block.id}"),
    )
    RoundExerciseTitle(ex, actions)
    SetupChips(ex, bar = null, actions)
    extras.exerciseHeader(ex)
    ex.note?.let { Note(it) }
    SetRow("${selected + 1}", set, Values.inputFields(ex, live), live, target, actions, extras, roundSet = true)
    CopyChip(block, ex, r, live, actions)
    extras.exerciseFooter(ex)
}

/**
 * Under a circuit or EMOM set whose values differ from its exercise's other rounds: one tap copies
 * them there. In a workout, to the later ones not done ("this is too heavy, from now on"); in the
 * editor, to all of them.
 */
@Composable
private fun CopyChip(block: SBlock, ex: SExercise, index: Int, live: Boolean, actions: BlockActions) {
    val n = SessionOps.copyTargets(ex, index, after = live, skipDone = live).size
    if (n == 0) return
    val word = Values.roundWord(block, n)
    AssistChip(
        onClick = { actions.onCopyToRounds(ex.sets[index].id, after = live) },
        label = { Text(if (live) "Copy to $n later $word" else "Copy to $n other $word") },
        leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, Modifier.size(16.dp)) },
        modifier = Modifier.padding(horizontal = 16.dp).testTag("copy_rounds_${ex.id}"),
    )
}

@Composable
private fun ExerciseTitle(ex: SExercise, actions: BlockActions, menu: () -> Unit) {
    Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { actions.onExerciseTitle(ex.id) }) {
            Text(
                ex.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            HowLoggedLine(ex)
        }
        InfoButton(ex, actions)
        IconButton(onClick = menu, modifier = Modifier.testTag("exercise_menu_${ex.id}")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Exercise actions")
        }
    }
}

/**
 * An exercise's name in a circuit or EMOM: tap it or its ⋮ for its menu (change exercise, smart
 * shuffle, …), or (i) for its info.
 */
@Composable
private fun RoundExerciseTitle(ex: SExercise, actions: BlockActions, modifier: Modifier = Modifier) {
    Row(modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { actions.onExerciseTitle(ex.id) }) {
            Text(
                ex.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HowLoggedLine(ex)
        }
        InfoButton(ex, actions)
        IconButton(onClick = { actions.onExerciseMenu(ex.id) }, modifier = Modifier.testTag("exercise_menu_${ex.id}")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Exercise actions")
        }
    }
}

@Composable
private fun HowLoggedLine(ex: SExercise) = HowLoggedLine(ex.name, "how_logged_${ex.id}")

/**
 * The chips under an exercise's name: its bar (in a workout, when loaded with plates; one for all
 * its sets) and its setup (the bench notch, a rower's damper). Nothing when it has neither.
 */
@Composable
private fun SetupChips(ex: SExercise, bar: BarState?, actions: BlockActions) {
    val setups = Setup.shown(ex.setup)
    if (bar == null && setups.isEmpty()) return
    // Tight under the name, or under its "per side" line. A name alone sits in the middle of a
    // row as tall as its buttons, so the chips move up into the space under it (the buttons are
    // at the far end, clear of them).
    val up = if (howLogged()[ex.name]?.subtitle == null) 10.dp else 0.dp
    Row(
        Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 4.dp)
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val shift = up.roundToPx()
                layout(p.width, p.height - shift) { p.place(0, -shift) }
            },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (bar != null) BarChoice(bar.kg, bar.usualKg, bar.choose, tag = "bar_${ex.id}", compact = true)
        for ((kind, value) in setups) {
            SetupChoice(ex.name, kind, value, { actions.onSetup(ex.id, kind.key, it) }, tag = setupTag(kind, ex.id))
        }
    }
}

@Composable
private fun InfoButton(ex: SExercise, actions: BlockActions) {
    IconButton(onClick = { actions.onInfo(ex.name) }, modifier = Modifier.testTag("exercise_info_${ex.id}")) {
        Icon(Icons.Outlined.Info, contentDescription = "About ${ex.name}")
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

@Composable
private fun SetRow(
    label: String,
    set: SSet,
    fields: List<Field>,
    live: Boolean,
    target: PadTarget?,
    actions: BlockActions,
    extras: BlockExtras,
    /** A circuit or EMOM set: [label] is its round, shown only in a workout (the chips show it otherwise). */
    roundSet: Boolean,
    /** What to do to the bar for this set ("Put on 2.5"), shown under it; dimmed once it is done. */
    plates: String? = null,
) {
    val showLabel = !roundSet || live
    Column {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp).testTag("set_${set.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val record = extras.isRecord(set)
        // In the editor round sets have no number; a record still gets the left column, just for the mark.
        if (showLabel || record) {
            Column(Modifier.width(if (live) 40.dp else 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (showLabel && live) {
                    SetCircle(label, set, last = set.id == extras.lastPending, onTick = { actions.onTick(set.id) }, onFinish = { actions.onFinishTap(set.id) })
                } else if (showLabel) {
                    Text(
                        label,
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (set.warmup) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (record) {
                    Text(
                        "PR",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.testTag("pr_${set.id}"),
                    )
                }
            }
        }
        if (fields.isEmpty()) {
            Text("No values to plan", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
        fields.forEach { f ->
            ValueCell(
                text = Values.format(f, set.values[f]),
                unit = Values.label(f),
                selected = target == PadTarget(set.id, f),
                done = set.done,
                onClick = { actions.onCell(set.id, f) },
                tag = "cell_${set.id}_${f.column}",
            )
        }
        SetFlags(set, roundSet = roundSet)
        if (set.id in extras.holdable) {
            IconButton(onClick = { actions.onStartHold(set.id) }, modifier = Modifier.size(36.dp).testTag("hold_${set.id}")) {
                Icon(Icons.Filled.PlayArrow, contentDescription = "Start the timer", modifier = Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        IconButton(onClick = { actions.onSetMenu(set.id) }, modifier = Modifier.size(36.dp).testTag("set_menu_${set.id}")) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "Set actions", modifier = Modifier.size(20.dp))
        }
    }
    if (plates != null) {
        Text(
            plates,
            style = MaterialTheme.typography.bodySmall,
            color = if (set.done) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 58.dp, end = 16.dp, bottom = 2.dp).testTag("plates_${set.id}"),
        )
    }
    // A comment, planned or written, is read in full under its set.
    if (!set.comment.isNullOrBlank()) {
        Text(
            "“${set.comment}”",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = if (!showLabel) 16.dp else if (live) 58.dp else 42.dp, end = 16.dp, bottom = 4.dp).testTag("set_comment_${set.id}"),
        )
    }
    }
}

/** The green of a done set (its circle, and the card of a block with every set done). */
private fun doneGreen(dark: Boolean): Color = if (dark) Color(0xFF81C784) else Color(0xFF2E7D32)

/**
 * The set's number in a circle; tapping it marks the set done (or not), and a done set's circle
 * turns green. It is a checkbox to accessibility services and UI tests. On the workout's [last]
 * set a quick second tap finishes the workout instead of unticking it ([FinishTap]).
 */
@Composable
private fun SetCircle(label: String, set: SSet, last: Boolean, onTick: () -> Unit, onFinish: () -> Unit) {
    val timeout = LocalViewConfiguration.current.doubleTapTimeoutMillis
    val taps = remember(timeout) { FinishTap(timeout) }
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val green = doneGreen(dark)
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (set.done) green.copy(alpha = if (dark) 0.28f else 0.16f) else Color.Transparent)
            .border(if (set.done) 2.dp else 1.5.dp, if (set.done) green else scheme.outline, CircleShape)
            .toggleable(value = set.done, role = Role.Checkbox, onValueChange = {
                when (taps.tap(SystemClock.uptimeMillis(), last)) {
                    FinishTap.Action.Tick -> onTick()
                    FinishTap.Action.Finish -> onFinish()
                }
            })
            .semantics { contentDescription = if (set.done) "Set $label, done" else "Set $label, mark done" }
            .testTag("tick_${set.id}"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (set.done) FontWeight.Bold else FontWeight.Normal,
            color = when {
                set.done -> green
                set.warmup -> scheme.tertiary
                else -> scheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun SetFlags(set: SSet, roundSet: Boolean) {
    // Exercise blocks show warm-ups in the set label; a round's set has no label, so it says so here.
    val short = listOfNotNull("WU".takeIf { roundSet && set.warmup }, "MAX".takeIf { set.max }, "FAIL".takeIf { set.fail }).joinToString(" ")
    if (short.isNotEmpty()) {
        Text(short, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun RowScope.ValueCell(text: String, unit: String, selected: Boolean, done: Boolean, onClick: () -> Unit, tag: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = when {
            selected -> colors.primaryContainer
            done -> colors.secondaryContainer
            else -> colors.surfaceContainerHighest
        },
        modifier = Modifier.weight(1f).height(48.dp).testTag(tag),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text.ifEmpty { "–" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (text.isEmpty()) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 1,
                )
                Text(unit, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}
