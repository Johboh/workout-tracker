package dev.johboh.workouttracker.ui.blocks

import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SExercise
import dev.johboh.workouttracker.domain.model.Session
import dev.johboh.workouttracker.domain.session.EmomPlans
import dev.johboh.workouttracker.domain.session.SessionOps
import dev.johboh.workouttracker.domain.session.Warmups
import dev.johboh.workouttracker.ui.common.Values
import dev.johboh.workouttracker.ui.common.barState

/** The server's suggestions for another exercise ("Swap exercise" in the API); "Change exercise" is your own pick. */
const val SMART_SHUFFLE = "Smart shuffle"

/** The menu sheet that is open. */
sealed interface Sheet {
    data class SetMenu(val setId: Long) : Sheet
    data class BlockMenu(val blockId: Long) : Sheet
    data class ExerciseMenu(val exerciseId: Long) : Sheet
}

/** The small dialog that is open. */
sealed interface EditDialog {
    data class SetComment(val setId: Long) : EditDialog
    data class ExerciseNote(val exerciseId: Long) : EditDialog
    /** The EMOM sheet: a new EMOM, or one to edit (EmomPlans). */
    data class EmomSetup(val plan: dev.johboh.workouttracker.domain.session.EmomPlan) : EditDialog
    data class Setup(val exerciseId: Long, val key: String) : EditDialog
    /** The rest time after an exercise's sets. */
    data class Rest(val exerciseName: String) : EditDialog
}

/** What a picker run is for. */
sealed interface PickFor {
    data object Exercises : PickFor
    data object Circuit : PickFor
    data object Emom : PickFor
    data class AddToBlock(val blockId: Long) : PickFor
    data class Change(val exerciseId: Long) : PickFor

    val multi: Boolean get() = this !is Change
    val title: String
        get() = when (this) {
            Exercises -> "Add exercises"
            Circuit -> "Exercises for the circuit"
            Emom -> "Exercises for the EMOM"
            is AddToBlock -> "Add to the block"
            is Change -> "Change exercise"
        }
}

/** What the picker opens with: the run, and what it needs to know of the workout. */
data class PickerArgs(
    val title: String,
    val multi: Boolean,
    /** Change exercise: the exercise being changed. */
    val similarTo: String? = null,
    /** Adding: what the workout has so far, for the Smart shuffle section. */
    val workout: List<String> = emptyList(),
    val templateId: String? = null,
    /** A workout being done (false: a template being edited, or a past workout). */
    val skipRecent: Boolean = true,
) {
    companion object {
        fun of(p: PickFor, s: Session?, skipRecent: Boolean = true): PickerArgs = PickerArgs(
            title = p.title,
            multi = p.multi,
            similarTo = (p as? PickFor.Change)?.let { c -> s?.blocks?.flatMap { it.exercises }?.firstOrNull { it.id == c.exerciseId }?.name },
            workout = s?.blocks?.flatMap { b -> b.exercises.map { it.name } }?.distinct().orEmpty(),
            templateId = s?.templateId,
            skipRecent = skipRecent,
        )
    }
}

/** Everything the menus can ask for; the editor and the workout implement it. */
interface MenuActions {
    fun edit(op: (Session) -> Session)
    fun deleteSet(setId: Long)
    fun pick(p: PickFor)
    fun dialog(d: EditDialog)
    fun info(exerciseName: String)

    /** The time now, for the EMOM sheet (which minute is running). */
    fun now(): Long = System.currentTimeMillis()

    /**
     * The rest timer's length after this exercise's sets, in seconds (0: none); null for the
     * default. Kept per exercise name; in a workout being trained.
     */
    val canRest: Boolean get() = false
    fun restOf(exerciseName: String): Int? = null
    fun setRest(exerciseName: String, seconds: Int?) {}
    /** The default rest, seconds (Settings), for the rest dialog. */
    fun defaultRest(): Int = 0

    /** "History and records": the exercise's history screen; in a workout being trained. */
    val canHistory: Boolean get() = false
    fun history(exerciseName: String) {}

    /** Smart shuffle (the server suggests what to do instead): in a workout being trained, and in the editor. */
    val canSwap: Boolean get() = false
    fun swap(exerciseId: Long) {}

    /** Removing a whole block or exercise: the workout asks first when sets are done. */
    fun deleteBlock(blockId: Long) = edit { SessionOps.deleteBlock(it, blockId) }
    fun removeExercise(exerciseId: Long) = edit { SessionOps.removeExercise(it, exerciseId) }
}

object PadOrder {
    /** The cells of the block holding [target], in the order Next walks them. */
    fun cells(s: Session, target: PadTarget, live: Boolean): List<PadTarget> {
        val loc = SessionOps.locate(s, target.setId) ?: return emptyList()
        val b = loc.block
        return if (b.type == BlockType.Exercise) {
            val ex = b.exercises.first()
            ex.sets.flatMap { set -> Values.inputFields(ex, live).map { PadTarget(set.id, it) } }
        } else if (b.type == BlockType.Emom) {
            // An EMOM shows one interval at a time: Next stays within the set shown.
            Values.inputFields(loc.exercise, live).map { PadTarget(target.setId, it) }
        } else {
            val round = loc.index
            b.exercises.flatMap { ex ->
                val set = ex.sets.getOrNull(round) ?: return@flatMap emptyList()
                Values.inputFields(ex, live).map { PadTarget(set.id, it) }
            }
        }
    }

    /** The cell after [target], or null at the end of the block. */
    fun next(s: Session, target: PadTarget, live: Boolean): PadTarget? {
        val cells = cells(s, target, live)
        val i = cells.indexOf(target)
        return if (i < 0) null else cells.getOrNull(i + 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MenuSheet(session: Session, sheet: Sheet, actions: MenuActions, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        // Scrolls: on a small screen, or with large text, an exercise's menu is taller than the sheet.
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 8.dp)) {
            when (sheet) {
                is Sheet.SetMenu -> SetMenu(session, sheet.setId, actions, onDismiss)
                is Sheet.BlockMenu -> BlockMenu(session, sheet.blockId, actions, onDismiss)
                is Sheet.ExerciseMenu -> ExerciseMenu(session, sheet.exerciseId, actions, onDismiss)
            }
        }
    }
}

@Composable
private fun SetMenu(s: Session, setId: Long, a: MenuActions, close: () -> Unit) {
    val loc = SessionOps.locate(s, setId) ?: return close()
    val set = loc.exercise.sets[loc.index]
    val roundBlock = loc.block.type != BlockType.Exercise
    val emom = loc.block.type == BlockType.Emom
    val exerciseIndex = loc.block.exercises.indexOfFirst { it.id == loc.exercise.id }
    Title(
        when {
            emom -> "${loc.exercise.name} · ${Values.emomInterval(loc.block, exerciseIndex, loc.index)}"
            roundBlock -> "${loc.exercise.name} · round ${loc.index + 1}"
            else -> "${loc.exercise.name} · set ${loc.index + 1}"
        },
    )
    if (!roundBlock) Toggle("Warm-up", set.warmup, "toggle_warmup") { a.edit { SessionOps.setWarmup(it, setId, !set.warmup) } }
    Toggle("Max reps", set.max, "toggle_max") { a.edit { SessionOps.setMax(it, setId, !set.max) } }
    Toggle("To failure", set.fail, "toggle_fail") { a.edit { SessionOps.setFail(it, setId, !set.fail) } }
    Item(Icons.Outlined.ChatBubbleOutline, if (set.comment.isNullOrBlank()) "Add comment" else "Comment: ${set.comment}") {
        close(); a.dialog(EditDialog.SetComment(setId))
    }
    if (roundBlock) {
        // Its values into the exercise's other rounds: those after it, or all of them.
        val skipDone = s.mode == dev.johboh.workouttracker.domain.model.SessionMode.Live
        val later = SessionOps.copyTargets(loc.exercise, loc.index, after = true, skipDone = skipDone).size
        val all = SessionOps.copyTargets(loc.exercise, loc.index, after = false, skipDone = skipDone).size
        if (later > 0 && later != all) {
            Item(Icons.Outlined.ContentCopy, "Copy to the ${Values.roundWord(loc.block, 2)} after", "copy_after") {
                close(); a.edit { SessionOps.copyToRounds(it, setId, after = true) }
            }
        }
        if (all > 0) {
            Item(Icons.Outlined.ContentCopy, "Copy to all ${Values.roundWord(loc.block, 2)}", "copy_all") {
                close(); a.edit { SessionOps.copyToRounds(it, setId, after = false) }
            }
        }
        if (!emomOn(loc.block, a)) {
            Item(Icons.Outlined.RemoveCircleOutline, if (emom) "Remove ${Values.emomRound(loc.block, loc.index)}" else "Remove round ${loc.index + 1}", "remove_round") {
                close(); a.edit { SessionOps.removeRound(it, loc.block.id, loc.index) }
            }
        }
    } else {
        if (loc.index > 0) Item(Icons.Outlined.ArrowUpward, "Move up") { a.edit { SessionOps.moveSet(it, setId, loc.index - 1) } }
        if (loc.index < loc.exercise.sets.size - 1) {
            Item(Icons.Outlined.ArrowDownward, "Move down") { a.edit { SessionOps.moveSet(it, setId, loc.index + 1) } }
        }
        Item(Icons.Outlined.Delete, "Delete set", "delete_set") { close(); a.deleteSet(setId) }
    }
}

@Composable
private fun BlockMenu(s: Session, blockId: Long, a: MenuActions, close: () -> Unit) {
    val index = s.blocks.indexOfFirst { it.id == blockId }
    val block = s.blocks.getOrNull(index) ?: return close()
    if (block.type == BlockType.Exercise) {
        val ex = block.exercises.first()
        Title(ex.name)
        Item(Icons.Outlined.Info, "About this exercise") { close(); a.info(ex.name) }
        if (a.canHistory) Item(Icons.Outlined.Insights, "History and records", "exercise_history_menu") { close(); a.history(ex.name) }
        if (a.canRest) {
            val own = a.restOf(ex.name)
            val label = when (own) {
                null -> "Rest time"
                0 -> "Rest time: none"
                else -> "Rest time: ${Values.duration(own)}"
            }
            Item(Icons.Outlined.Timer, label, "exercise_rest") { close(); a.dialog(EditDialog.Rest(ex.name)) }
        }
        WarmupsItem(ex, a, close)
        if (a.canSwap) Item(Icons.Outlined.Shuffle, SMART_SHUFFLE, "swap_exercise") { close(); a.swap(ex.id) }
        Item(Icons.Outlined.SwapHoriz, "Change exercise", "change_exercise") { close(); a.pick(PickFor.Change(ex.id)) }
        Item(Icons.AutoMirrored.Outlined.Notes, if (ex.note.isNullOrBlank()) "Add note" else "Edit note") {
            close(); a.dialog(EditDialog.ExerciseNote(ex.id))
        }
        SetupItems(ex, a, close)
    } else {
        Title("${Values.blockLabel(block.type)} · ${block.exercises.joinToString(", ") { it.name }}")
        val locked = emomOn(block, a)
        if (locked) {
            LockedNote()
        } else {
            Item(Icons.Outlined.Add, "Add exercise to this ${Values.blockLabel(block.type).lowercase()}", "add_to_block") {
                close(); a.pick(PickFor.AddToBlock(blockId))
            }
        }
        if (block.type == BlockType.Emom) {
            // Interval, length, and the values of every minute, one line per exercise.
            Item(Icons.Outlined.Timer, "Edit EMOM", "emom_edit") {
                close(); EmomPlans.forBlock(s, blockId)?.let { a.dialog(EditDialog.EmomSetup(it)) }
            }
        }
        if (block.rounds > 1 && !locked) {
            val label = if (block.type == BlockType.Emom) Values.emomRound(block, block.selectedRound) else "round ${block.selectedRound + 1}"
            Item(Icons.Outlined.RemoveCircleOutline, "Remove $label", "remove_round") {
                close(); a.edit { SessionOps.removeRound(it, blockId, block.selectedRound) }
            }
        }
    }
    if (index > 0) Item(Icons.Outlined.ArrowUpward, "Move up") { a.edit { SessionOps.moveBlock(it, blockId, index - 1) } }
    if (index < s.blocks.size - 1) Item(Icons.Outlined.ArrowDownward, "Move down") { a.edit { SessionOps.moveBlock(it, blockId, index + 1) } }
    Item(Icons.Outlined.Delete, if (block.type == BlockType.Exercise) "Remove exercise" else "Delete ${Values.blockLabel(block.type).lowercase()}", "delete_block") {
        close(); a.deleteBlock(blockId)
    }
}

/**
 * "Add warm-up sets: 20 · 40 · 60 · 80 kg" ([Warmups]), for a weight-and-reps exercise with no
 * warm-ups yet and nothing done, from its first set's weight on its bar (if it has one).
 */
@Composable
private fun WarmupsItem(ex: SExercise, a: MenuActions, close: () -> Unit) {
    val bar = barState(ex.name)?.kg
    if (Field.Weight !in ex.fields || Field.Reps !in ex.fields) return
    if (ex.sets.any { it.warmup || it.done }) return
    val plan = Warmups.plan(ex.sets.firstOrNull()?.values?.weight ?: return, bar)
    if (plan.isEmpty()) return
    val label = "Add warm-up sets: " + plan.joinToString(" · ") { Values.number(it.weightKg) } + " kg"
    Item(Icons.Outlined.LocalFireDepartment, label, "add_warmups") { close(); a.edit { SessionOps.addWarmups(it, ex.id, bar) } }
}

@Composable
private fun ExerciseMenu(s: Session, exerciseId: Long, a: MenuActions, close: () -> Unit) {
    val block = SessionOps.blockOfExercise(s, exerciseId) ?: return close()
    val index = block.exercises.indexOfFirst { it.id == exerciseId }
    val ex = block.exercises[index]
    Title(ex.name)
    Item(Icons.Outlined.Info, "About this exercise") { close(); a.info(ex.name) }
    if (a.canHistory) Item(Icons.Outlined.Insights, "History and records", "exercise_history_menu") { close(); a.history(ex.name) }
    if (a.canSwap) Item(Icons.Outlined.Shuffle, SMART_SHUFFLE, "swap_exercise") { close(); a.swap(ex.id) }
    Item(Icons.Outlined.SwapHoriz, "Change exercise", "change_exercise") { close(); a.pick(PickFor.Change(ex.id)) }
    Item(Icons.AutoMirrored.Outlined.Notes, if (ex.note.isNullOrBlank()) "Add note" else "Edit note") {
        close(); a.dialog(EditDialog.ExerciseNote(ex.id))
    }
    // Under a single exercise it is a button; in a circuit or EMOM there is only this.
    if (a.canHistory && block.type != BlockType.Exercise) Values.hiddenLabel(ex)?.let { fields ->
        Item(Icons.Outlined.Add, "Also log $fields", "show_fields") { close(); a.edit { SessionOps.showAllFields(it, ex.id) } }
    }
    SetupItems(ex, a, close)
    // While an EMOM runs, its minutes follow the order and number of its exercises: both stay.
    if (emomOn(block, a)) return LockedNote()
    if (block.type != BlockType.Exercise) {
        if (index > 0) Item(Icons.Outlined.ArrowUpward, "Move up") { a.edit { SessionOps.moveExercise(it, exerciseId, index - 1) } }
        if (index < block.exercises.size - 1) {
            Item(Icons.Outlined.ArrowDownward, "Move down") { a.edit { SessionOps.moveExercise(it, exerciseId, index + 1) } }
        }
    }
    Item(Icons.Outlined.Delete, "Remove exercise", "remove_exercise") { close(); a.removeExercise(exerciseId) }
}

/**
 * An EMOM that has started and is not stopped (running, paused or getting ready): each minute
 * runs exercise k mod n, so adding, removing or moving exercises, or removing a round, would
 * change what the minutes still to come run.
 */
private fun emomOn(block: dev.johboh.workouttracker.domain.model.SBlock, a: MenuActions): Boolean =
    block.type == BlockType.Emom && dev.johboh.workouttracker.domain.time.EmomMath.isOn(block, a.now())

@Composable
private fun LockedNote() {
    Text(
        "While the EMOM runs, exercises can't be added, removed or moved. Stop it first, or shorten it with Edit EMOM.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).testTag("emom_locked"),
    )
}

/**
 * "Bench notch" or "Damper", with ": 3" when it has one, in the menu of an exercise the library
 * gives that setup ("setup": ["incline"] for incline and decline bench exercises, ["damper"] for a
 * rowing machine).
 */
@Composable
private fun SetupItems(ex: dev.johboh.workouttracker.domain.model.SExercise, a: MenuActions, close: () -> Unit) {
    val kinds = dev.johboh.workouttracker.ui.common.howLogged()[ex.name]?.setupKinds.orEmpty()
    for (kind in kinds) {
        val value = dev.johboh.workouttracker.domain.model.Setup.value(ex.setup, kind.key)
        val tag = if (kind.key == dev.johboh.workouttracker.domain.model.Setup.INCLINE) "bench_notch" else "setup_${kind.key}"
        Item(Icons.Outlined.Tune, if (value != null) "${kind.title}: $value" else kind.title, tag) {
            close(); a.dialog(EditDialog.Setup(ex.id, kind.key))
        }
    }
}

@Composable
private fun Title(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
}

@Composable
private fun Item(icon: ImageVector, text: String, tag: String? = null, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        leadingContent = { Icon(icon, null) },
        modifier = Modifier.fillMaxWidth().let { if (tag != null) it.testTag(tag) else it }
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
    )
}

@Composable
private fun Toggle(text: String, on: Boolean, tag: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(text) },
        trailingContent = { Switch(checked = on, onCheckedChange = { onClick() }) },
        modifier = Modifier.fillMaxWidth().testTag(tag).clickable(onClick = onClick).padding(horizontal = 8.dp),
    )
}

/** A one-line or multi-line text input dialog. */
@Composable
fun TextInputDialog(
    title: String,
    initial: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
    singleLine: Boolean = false,
    /** A line above the field. */
    message: String? = null,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                message?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = singleLine,
                    minLines = if (singleLine) 1 else 2,
                    modifier = Modifier.fillMaxWidth().testTag("dialog_text"),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text) }, modifier = Modifier.testTag("dialog_save")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** "90" → 90; "1:30" → 90; "1:00:00" → 3600; otherwise null. */
fun parseDuration(text: String): Int? {
    val parts = text.trim().split(':')
    if (parts.isEmpty() || parts.size > 3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
    val total = parts.fold(0L) { acc, p -> acc * 60 + p.toLong() }
    return total.takeIf { it in 1..86_400 }?.toInt()
}

/** The dialogs of [EditDialog], wired to the session. */
@Composable
fun EditDialogs(session: Session, dialog: EditDialog, actions: MenuActions, onDismiss: () -> Unit) {
    when (dialog) {
        is EditDialog.SetComment -> {
            val loc = SessionOps.locate(session, dialog.setId) ?: return onDismiss()
            TextInputDialog("Set comment", loc.exercise.sets[loc.index].comment.orEmpty(), onDismiss, onSave = { t ->
                actions.edit { SessionOps.setSetComment(it, dialog.setId, t.takeIf { s -> s.isNotBlank() }) }
                onDismiss()
            })
        }
        is EditDialog.ExerciseNote -> {
            val ex = session.blocks.flatMap { it.exercises }.firstOrNull { it.id == dialog.exerciseId } ?: return onDismiss()
            TextInputDialog("Note for ${ex.name}", ex.note.orEmpty(), onDismiss, onSave = { t ->
                actions.edit { SessionOps.setExerciseNote(it, dialog.exerciseId, t.takeIf { s -> s.isNotBlank() }) }
                onDismiss()
            })
        }
        is EditDialog.Setup -> {
            val ex = session.blocks.flatMap { it.exercises }.firstOrNull { it.id == dialog.exerciseId } ?: return onDismiss()
            val kind = dev.johboh.workouttracker.domain.model.Setup.kind(dialog.key) ?: return onDismiss()
            dev.johboh.workouttracker.ui.common.SetupPicker(
                kind = kind,
                exercise = ex.name,
                value = dev.johboh.workouttracker.domain.model.Setup.value(ex.setup, kind.key),
                onPick = { v ->
                    actions.edit { SessionOps.setSetup(it, dialog.exerciseId, kind.key, v) }
                    onDismiss()
                },
                onDismiss = onDismiss,
            )
        }
        is EditDialog.Rest -> RestDialog(
            exercise = dialog.exerciseName,
            current = actions.restOf(dialog.exerciseName),
            default = actions.defaultRest(),
            onPick = { v ->
                actions.setRest(dialog.exerciseName, v)
                onDismiss()
            },
            onDismiss = onDismiss,
        )
        is EditDialog.EmomSetup -> {
            val plan = dialog.plan
            EmomSetupDialog(
                plan,
                intervalLocked = EmomPlans.intervalLocked(session, plan),
                minRounds = EmomPlans.minRounds(session, plan, actions.now()),
                onDismiss = onDismiss,
                onSave = { p ->
                    actions.edit { EmomPlans.apply(it, p, actions.now()) }
                    onDismiss()
                },
            )
        }
    }
}

/** The rest times offered for an exercise, seconds; 0 is no rest timer. */
private val REST_CHOICES = listOf(30, 45, 60, 90, 120, 150, 180, 240, 300, 0)

/** "Rest after Squat": the default (Settings), a time, or no rest timer. */
@Composable
private fun RestDialog(exercise: String, current: Int?, default: Int, onPick: (Int?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rest after $exercise") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                @Composable
                fun Choice(label: String, value: Int?, tag: String) = Row(
                    Modifier.fillMaxWidth().clickable { onPick(value) }.padding(vertical = 10.dp).testTag(tag),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = current == value, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
                Choice("Default (${if (default > 0) Values.duration(default) else "none"})", null, "rest_choice_default")
                REST_CHOICES.forEach { sec -> Choice(if (sec == 0) "No rest timer" else Values.duration(sec), sec, "rest_choice_$sec") }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
