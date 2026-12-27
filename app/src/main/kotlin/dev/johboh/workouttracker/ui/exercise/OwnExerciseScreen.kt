package dev.johboh.workouttracker.ui.exercise

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.repo.ExerciseRenames
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.OwnExercise
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.kinds.NameDefaults
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.stats.Muscles
import dev.johboh.workouttracker.domain.time.Clock
import dev.johboh.workouttracker.ui.muscles.ExerciseFigure
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OwnExerciseState(
    val loading: Boolean = true,
    val name: String = "",
    val type: String = Muscles.STRENGTH,
    /** Null: follows the name and the type until the user picks one. */
    val picked: ExerciseKind? = null,
    /** The fields of the exercise being changed, when they are those of no kind. */
    val fieldsNow: List<Field>? = null,
    val equipment: String? = null,
    val primary: List<String> = emptyList(),
    val secondary: List<String> = emptyList(),
    /** Null: follows the name. */
    val sidePicked: Boolean? = null,
    val handPicked: Boolean? = null,
    val groups: Map<String, List<String>> = emptyMap(),
    val error: String? = null,
    val saving: Boolean = false,
    val saved: String? = null,
) {
    /** Null: the exercise keeps its own [fieldsNow]. */
    val kind: ExerciseKind? get() = picked ?: if (fieldsNow != null) null else KindGuesser.guess(name, type.takeIf { it == Muscles.CARDIO })
    val fields: List<Field> get() = kind?.fields ?: fieldsNow!!
    val perSide: Boolean get() = sidePicked ?: NameDefaults.of(name).perSide
    val perHand: Boolean get() = handPicked ?: NameDefaults.of(name).perHand
}

/** [edit]: the exercise to change; null for a new one. */
class OwnExerciseViewModel(
    name: String,
    private val edit: String?,
    private val exercises: ExerciseRepo,
    private val renames: ExerciseRenames,
    private val groups: suspend () -> Map<String, List<String>>,
    private val clock: Clock,
    private val onChanged: () -> Unit,
) : ViewModel() {
    private val _state = MutableStateFlow(OwnExerciseState(name = name.replaceFirstChar(Char::uppercase)))
    val state: StateFlow<OwnExerciseState> = _state

    init {
        viewModelScope.launch {
            val e = edit?.let { exercises.get(it) }
            val g = groups()
            _state.update { s ->
                if (e == null) return@update s.copy(loading = false, groups = g)
                val d = exercises.details(e)
                val fields = Field.parseColumns(e.columns) ?: ExerciseKind.WeightReps.fields
                val kind = ExerciseKind.entries.firstOrNull { it.fields.sorted() == fields }
                s.copy(
                    loading = false, groups = g, name = e.name, type = e.type ?: Muscles.STRENGTH, picked = kind, fieldsNow = fields.takeIf { kind == null },
                    equipment = e.equipment, primary = d.primaryMuscles, secondary = d.secondaryMuscles, sidePicked = e.perSide, handPicked = e.perHand,
                )
            }
        }
    }

    fun change(block: (OwnExerciseState) -> OwnExerciseState) = _state.update { block(it).copy(error = null) }

    fun save() {
        val s = _state.value
        if (s.saving || s.loading) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            val name = s.name.trim().replace(Regex("""\s+"""), " ")
            val problem = exercises.saveOwn(OwnExercise(name, s.type, s.fields, s.equipment, s.primary, s.secondary, s.perSide, s.perHand), edit, s.groups)
            if (problem == null) {
                if (edit != null && edit != name) renames.rename(edit, name, clock.now())
                onChanged()
            }
            _state.update { it.copy(saving = false, error = problem, saved = name.takeIf { problem == null }) }
        }
    }
}

/** The form for an exercise of the user's own. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OwnExerciseScreen(name: String, edit: String?, onSaved: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: OwnExerciseViewModel = viewModel {
        val c = context.container
        OwnExerciseViewModel(name, edit, c.exercises, c.renames, c.library::groups, c.clock, c.syncScheduler::request)
    }
    val s by vm.state.collectAsStateWithLifecycle()
    s.saved?.let { LaunchedEffect(it) { onSaved(it) } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (edit == null) "Your own exercise" else "Edit exercise") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding()) {
                Button(
                    onClick = vm::save,
                    enabled = s.name.isNotBlank() && !s.saving && !s.loading,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).testTag("own_save"),
                ) { Text("Save") }
            }
        },
    ) { padding ->
        if (s.loading) return@Scaffold
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(vertical = 8.dp).testTag("own_exercise"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = s.name,
                onValueChange = { text -> vm.change { it.copy(name = text) } },
                label = { Text("Name") },
                singleLine = true,
                isError = s.error != null,
                supportingText = s.error?.let { { Text(it, Modifier.testTag("own_error")) } },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("own_name"),
            )
            Title("What kind of exercise is it?")
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OwnExercise.TYPES.forEach { t ->
                    FilterChip(selected = s.type == t, onClick = { vm.change { it.copy(type = t) } }, label = { Text(t.capital()) }, modifier = Modifier.testTag("own_type_$t"))
                }
            }
            Title("What do you write down for each set?")
            FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.fieldsNow != null) {
                    FilterChip(selected = s.kind == null, onClick = { vm.change { it.copy(picked = null) } }, label = { Text("As it is now") })
                }
                ExerciseKind.entries.forEach { k ->
                    FilterChip(selected = s.kind == k, onClick = { vm.change { it.copy(picked = k) } }, label = { Text(k.label) }, modifier = Modifier.testTag("own_kind_$k"))
                }
            }
            Choice("Equipment", s.equipment?.capital() ?: "Not chosen", "own_equipment") { close ->
                DropdownMenuItem(text = { Text("None") }, onClick = { vm.change { it.copy(equipment = null) }; close() })
                OwnExercise.EQUIPMENT.forEach { q ->
                    DropdownMenuItem(text = { Text(q.capital()) }, onClick = { vm.change { it.copy(equipment = q) }; close() })
                }
            }
            MusclesChoice("Muscles it trains most", s.primary, s.groups, "own_primary") { chosen -> vm.change { it.copy(primary = chosen, secondary = it.secondary - chosen.toSet()) } }
            MusclesChoice("Muscles that help", s.secondary, s.groups, "own_secondary") { chosen -> vm.change { it.copy(secondary = chosen, primary = it.primary - chosen.toSet()) } }
            if (s.type != Muscles.MOBILITY && (s.primary.isNotEmpty() || s.secondary.isNotEmpty())) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ExerciseFigure(s.name, if (s.type == Muscles.CARDIO) Muscles.CARDIO else Muscles.STRENGTH, s.primary, s.secondary, width = 200.dp)
                }
            }
            Toggle("One side at a time", "You write down the reps of one side.", s.perSide, "own_per_side") { on -> vm.change { it.copy(sidePicked = on) } }
            Toggle("A weight in each hand", "You write down the weight in one hand.", s.perHand, "own_per_hand") { on -> vm.change { it.copy(handPicked = on) } }
        }
    }
}

private fun String.capital() = replaceFirstChar(Char::uppercase)

@Composable
private fun Title(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))

@Composable
private fun Toggle(title: String, text: String, on: Boolean, tag: String, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = { Text(text) },
    trailingContent = { Switch(checked = on, onCheckedChange = null) },
    modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange).testTag(tag),
)

@Composable
private fun Choice(title: String, value: String, tag: String, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(title) },
            supportingContent = { Text(value) },
            trailingContent = { Icon(Icons.Filled.ArrowDropDown, null) },
            modifier = Modifier.clickable { open = true }.testTag(tag),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) { items { open = false } }
    }
}

@Composable
private fun MusclesChoice(title: String, chosen: List<String>, groups: Map<String, List<String>>, tag: String, onChosen: (List<String>) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(chosen.joinToString(", ").ifEmpty { "Not chosen" }) },
        trailingContent = { Icon(Icons.Filled.ArrowDropDown, null) },
        modifier = Modifier.clickable { open = true }.testTag(tag),
    )
    if (!open) return
    var now by remember { mutableStateOf(chosen) }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                groups.values.flatten().distinct().sorted().forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().toggleable(m in now, role = Role.Checkbox) { on -> now = if (on) now + m else now - m }.testTag("muscle_$m"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = m in now, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(m)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false; onChosen(now) }, modifier = Modifier.testTag("muscles_ok")) { Text("OK") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}
