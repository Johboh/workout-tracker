package dev.johboh.workouttracker.ui.picker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Shuffle
import androidx.compose.material3.LinearProgressIndicator
import dev.johboh.workouttracker.data.lucky.Lucky
import dev.johboh.workouttracker.ui.workout.SwapTag
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.db.ExerciseEntity
import dev.johboh.workouttracker.data.muscles.RecoveringMuscles
import dev.johboh.workouttracker.data.repo.ExerciseRepo
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.model.ExerciseKind
import dev.johboh.workouttracker.ui.muscles.RecoveringLine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PickerState(
    val loading: Boolean = true,
    val filter: ExerciseSearch.Filter = ExerciseSearch.Filter(),
    val results: List<ExerciseEntity> = emptyList(),
    val uses: Map<String, Int> = emptyMap(),
    val types: List<String> = emptyList(),
    val equipment: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val selected: List<String> = emptyList(),
    /** An exercise whose input fields are unknown: the kind dialog is open for it. */
    val askKind: String? = null,
    /** Change exercise: the exercise being changed (the Similar chip). */
    val similarTo: String? = null,
    /** With Similar on: each result's main muscles. */
    val muscles: Map<String, List<String>> = emptyMap(),
)

class ExercisePickerViewModel(
    private val exercises: ExerciseRepo,
    history: HistoryRepo,
    private val multi: Boolean,
    private val similarTo: String? = null,
    suggestFor: dev.johboh.workouttracker.data.swap.SuggestRequest? = null,
    suggestAdd: suspend (dev.johboh.workouttracker.data.swap.SuggestRequest) -> dev.johboh.workouttracker.data.net.ApiResult<dev.johboh.workouttracker.data.swap.SwapDto> =
        { dev.johboh.workouttracker.data.net.ApiResult.Offline(java.io.IOException("no server")) },
) : ViewModel() {
    /** The Smart shuffle section (adding only): exercises that fit the workout, from the server. */
    val suggest = SuggestController(suggestAdd, viewModelScope)

    /** Whether the workout had exercises when the picker opened (the section's subtitle). */
    val hasWorkout = suggestFor?.workout?.isNotEmpty() == true
    private val filter = MutableStateFlow(ExerciseSearch.Filter())
    private val selected = MutableStateFlow<List<String>>(emptyList())
    private val askKind = MutableStateFlow<String?>(null)
    private val uses = MutableStateFlow<Map<String, Int>?>(null)

    /** Set when a single pick is complete: the screen returns it. */
    val done = MutableStateFlow<List<String>?>(null)

    init {
        viewModelScope.launch { uses.value = history.exerciseUses() }
        suggestFor?.let(suggest::open)
    }

    /** The library's muscles, read once per library (only for Similar). */
    private var musclesOf: Pair<List<ExerciseEntity>, Map<String, ExerciseSearch.Muscles>>? = null
    private var alike: Pair<List<ExerciseEntity>, Map<String, Double>>? = null

    private fun muscles(lib: List<ExerciseEntity>): Map<String, ExerciseSearch.Muscles> =
        musclesOf?.takeIf { it.first === lib }?.second ?: lib.associate { e ->
            val d = exercises.details(e)
            e.name to ExerciseSearch.Muscles(e.type, d.primaryMuscles, d.secondaryMuscles, d.similar)
        }.also { musclesOf = lib to it }

    private fun alike(lib: List<ExerciseEntity>, name: String): Map<String, Double> =
        alike?.takeIf { it.first === lib }?.second
            ?: muscles(lib).let { m -> ExerciseSearch.similarTo(name, lib) { m.getValue(it.name) } }.also { alike = lib to it }

    val state: StateFlow<PickerState> = combine(
        exercises.observeLibrary(), filter, selected, askKind, uses,
    ) { lib, f, sel, ask, u ->
        val visible = lib.filter { !it.deprecated && it.present }
        val similar = if (f.similar && similarTo != null) alike(lib, similarTo) else null
        val results = ExerciseSearch.apply(lib, u.orEmpty(), f, similar)
        PickerState(
            loading = u == null,
            filter = f,
            results = results,
            similarTo = similarTo,
            muscles = if (similar != null) muscles(lib).let { m -> results.associate { it.name to m.getValue(it.name).primary } } else emptyMap(),
            uses = u.orEmpty(),
            types = visible.mapNotNull { it.type }.distinct().sorted(),
            equipment = visible.mapNotNull { it.equipment }.distinct().sorted(),
            categories = visible.flatMap { it.categories }.distinct().sorted(),
            selected = sel,
            askKind = ask,
        )
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PickerState(similarTo = similarTo))

    /** A filter chip changed: the query stays as typed (the field owns it, see [setQuery]). */
    fun setFilter(f: ExerciseSearch.Filter) = filter.update { f.copy(query = it.query) }

    /** The search text. */
    fun setQuery(q: String) = filter.update { it.copy(query = q) }

    /** The search text now, for the field's first value. */
    fun query(): String = filter.value.query

    fun toggle(name: String) {
        viewModelScope.launch {
            if (name !in selected.value && !exercises.knowsFields(name)) {
                askKind.value = name
                return@launch
            }
            pick(name)
        }
    }

    private fun pick(name: String) {
        if (!multi) {
            done.value = listOf(name)
            return
        }
        selected.update { if (name in it) it - name else it + name }
    }

    fun chooseKind(kind: ExerciseKind?) {
        val name = askKind.value ?: return
        askKind.value = null
        if (kind == null) return
        viewModelScope.launch {
            exercises.setFields(name, kind.fields)
            pick(name)
        }
    }

    fun confirm() { done.value = selected.value }
}

/** Search the library and pick one exercise, or several in order. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExercisePickerScreen(
    title: String,
    multi: Boolean,
    similarTo: String? = null,
    suggestFor: dev.johboh.workouttracker.data.swap.SuggestRequest? = null,
    /** For a workout done now: mark the exercises whose muscles are still recovering. */
    showRecovering: Boolean = false,
    /** The exercise the user just made: picked like a tap on it. */
    made: String? = null,
    consumeMade: () -> Unit = {},
    /** Make one, called what was searched for. */
    onNew: (String) -> Unit,
    onPicked: (List<String>) -> Unit,
    onInfo: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val vm: ExercisePickerViewModel = viewModel {
        ExercisePickerViewModel(context.container.exercises, context.container.history, multi, similarTo, suggestFor, context.container.swaps::suggestAdd)
    }
    val recovering by remember(showRecovering) { if (showRecovering) context.container.recovering else flowOf(RecoveringMuscles.NONE) }
        .collectAsStateWithLifecycle(RecoveringMuscles.NONE)
    val suggestState by vm.suggest.state.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val done by vm.done.collectAsStateWithLifecycle()
    done?.let { picked ->
        androidx.compose.runtime.LaunchedEffect(picked) { onPicked(picked) }
    }

    androidx.compose.runtime.LaunchedEffect(made) {
        if (made != null && made !in state.selected) vm.toggle(made)
        if (made != null) consumeMade()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
        bottomBar = {
            if (multi) {
                // Above the keyboard, so "Add" stays reachable while searching.
                Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding()) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (state.selected.isEmpty()) "Pick one or more" else state.selected.joinToString(", "),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(
                            onClick = vm::confirm,
                            enabled = state.selected.isNotEmpty(),
                            modifier = Modifier.testTag("picker_confirm"),
                        ) { Text("Add ${state.selected.size.takeIf { it > 0 } ?: ""}".trim()) }
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // The field keeps its own text: the list's state is worked out off the main thread, and
            // showing the query from it lost and reordered the letters being typed.
            var query by rememberSaveable { mutableStateOf(vm.query()) }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it; vm.setQuery(it) },
                placeholder = { Text("Search exercises") },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).testTag("picker_search"),
            )
            Filters(state, vm::setFilter)
            HorizontalDivider()
            if (state.loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (state.results.isEmpty()) {
                Column {
                    Text(
                        if (state.filter.similar) "No exercise in the library works the same main muscles."
                        else "No exercises match.",
                        modifier = Modifier.padding(24.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NewExercise(query.trim(), onNew)
                }
            } else {
                // Another search starts at its best match. Else the list stays with the exercise that was on top, which
                // can be far down now, and the matches are out of sight. After a look at an exercise it is where it was.
                val place = rememberSaveable(state.filter, saver = LazyListState.Saver) { LazyListState() }
                LazyColumn(Modifier.fillMaxSize().testTag("picker_list"), state = place) {
                    val f = state.filter
                    val st = suggestState
                    // Not while searching or filtering: then the list is what was asked for.
                    if (st != null && f.query.isBlank() && f.type == null && f.equipment == null && f.category == null) {
                        item(key = "suggest") {
                            SuggestSection(
                                st = st,
                                hasWorkout = vm.hasWorkout,
                                selected = state.selected,
                                recovering = recovering,
                                onToggle = vm::toggle,
                                onInfo = onInfo,
                                onShowOthers = vm.suggest::showOthers,
                                onRetry = vm.suggest::retry,
                            )
                        }
                    }
                    items(state.results, key = { it.name }) { e ->
                        val checked = e.name in state.selected
                        ListItem(
                            headlineContent = { Text(e.name) },
                            supportingContent = {
                                // Similar: the muscles, which are what makes it alike.
                                val muscles = state.muscles[e.name]?.takeIf { it.isNotEmpty() }?.joinToString(", ")
                                val parts = listOfNotNull(
                                    muscles,
                                    e.equipment,
                                    if (muscles != null) null else e.categories.firstOrNull(),
                                    state.uses[e.name]?.let { "$it× logged" },
                                )
                                Column {
                                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    RecoveringLine(recovering.of(e.name), Modifier.testTag("recovering_${e.name}"))
                                }
                            },
                            leadingContent = if (multi) ({ Checkbox(checked = checked, onCheckedChange = { vm.toggle(e.name) }) }) else null,
                            trailingContent = {
                                IconButton(onClick = { onInfo(e.name) }) { Icon(Icons.Outlined.Info, "About ${e.name}") }
                            },
                            modifier = Modifier.selectable(selected = checked, onClick = { vm.toggle(e.name) })
                                .testTag("pick_${e.name}"),
                        )
                    }
                    item(key = "new") { NewExercise(query.trim(), onNew) }
                }
            }
        }
    }

    state.askKind?.let { name -> KindDialog(name, onChoose = vm::chooseKind) }
}

/** At the end of the list, and when nothing was found. */
@Composable
private fun NewExercise(query: String, onNew: (String) -> Unit) = ListItem(
    headlineContent = { Text(if (query.isEmpty()) "Add your own exercise" else "Add “$query” as your own exercise") },
    supportingContent = { Text("For an exercise that is not in the list") },
    leadingContent = { Icon(Icons.Filled.Add, null, tint = MaterialTheme.colorScheme.primary) },
    modifier = Modifier.clickable { onNew(query) }.testTag("picker_new"),
)

/** Smart shuffle: exercises that fit the workout, picked like the list's (a tap selects one). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SuggestSection(
    st: SuggestState,
    hasWorkout: Boolean,
    selected: List<String>,
    recovering: RecoveringMuscles,
    onToggle: (String) -> Unit,
    onInfo: (String) -> Unit,
    onShowOthers: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("suggest_section")) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Shuffle, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(" Smart shuffle", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            if (hasWorkout) "Fits with the exercises already in the workout" else "For the muscles that need it most",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        st.options.forEachIndexed { i, o ->
            val checked = o.exercise in selected
            ListItem(
                headlineContent = { Text(o.exercise) },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (o.reason.isNotBlank()) Text(o.reason, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        RecoveringLine(recovering.of(o.exercise), Modifier.testTag("suggest_${i}_recovering"))
                        if (o.familiar == Lucky.NEW || o.familiar == Lucky.DONE_BEFORE || o.alsoIn != null) {
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                when (o.familiar) {
                                    Lucky.NEW -> SwapTag("New", MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
                                    Lucky.DONE_BEFORE -> SwapTag("Not done lately", MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                                o.alsoIn?.let { SwapTag("also in $it", MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer) }
                            }
                        }
                    }
                },
                leadingContent = { Checkbox(checked = checked, onCheckedChange = { onToggle(o.exercise) }) },
                trailingContent = { IconButton(onClick = { onInfo(o.exercise) }) { Icon(Icons.Outlined.Info, "About ${o.exercise}") } },
                modifier = Modifier.selectable(selected = checked, onClick = { onToggle(o.exercise) }).testTag("suggest_$i"),
            )
        }
        st.short?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(horizontal = 16.dp))
        }
        st.error?.let { e ->
            Text(e, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp).testTag("suggest_error"))
            TextButton(onClick = onRetry, modifier = Modifier.padding(horizontal = 4.dp).testTag("suggest_retry")) { Text("Try again") }
        }
        when {
            st.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp).testTag("suggest_loading"))
            st.error == null && !st.exhausted ->
                TextButton(onClick = onShowOthers, modifier = Modifier.padding(horizontal = 4.dp).testTag("suggest_others")) { Text("Show others") }
        }
        HorizontalDivider()
        Text(
            "All exercises",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun Filters(state: PickerState, set: (ExerciseSearch.Filter) -> Unit) {
    val f = state.filter
    Row(
        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        state.similarTo?.let { name ->
            FilterChip(
                selected = f.similar,
                onClick = { set(f.copy(similar = !f.similar)) },
                label = { Text("Similar to $name", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp)) },
                leadingIcon = { Icon(Icons.Outlined.Compare, null, Modifier.size(18.dp)) },
                modifier = Modifier.testTag("picker_similar"),
            )
        }
        FilterChip(
            selected = f.order == ExerciseSearch.Order.MostUsed,
            onClick = {
                set(f.copy(order = if (f.order == ExerciseSearch.Order.MostUsed) ExerciseSearch.Order.Name else ExerciseSearch.Order.MostUsed))
            },
            label = { Text(if (f.order == ExerciseSearch.Order.MostUsed) "Most used" else "A–Z") },
        )
        Dropdown("Type", f.type, state.types) { set(f.copy(type = it)) }
        Dropdown("Equipment", f.equipment, state.equipment) { set(f.copy(equipment = it)) }
        Dropdown("Muscle group", f.category, state.categories) { set(f.copy(category = it)) }
    }
}

@Composable
private fun Dropdown(label: String, value: String?, options: List<String>, onChange: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = value != null,
            onClick = { open = true },
            label = { Text(value?.replaceFirstChar(Char::uppercase) ?: label) },
            trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Any ${label.lowercase()}") }, onClick = { onChange(null); open = false })
            options.forEach { o ->
                DropdownMenuItem(text = { Text(o.replaceFirstChar(Char::uppercase)) }, onClick = { onChange(o); open = false })
            }
        }
    }
}

/** For an exercise whose input fields are unknown: what is logged for it. */
@Composable
private fun KindDialog(name: String, onChoose: (ExerciseKind?) -> Unit) {
    var kind by remember(name) { mutableStateOf(KindGuesser.guess(name, null)) }
    AlertDialog(
        onDismissRequest = { onChoose(null) },
        title = { Text("What do you log for $name?") },
        text = {
            Column {
                ExerciseKind.entries.forEach { k ->
                    Row(
                        Modifier.fillMaxWidth().clickable { kind = k }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = kind == k, onClick = { kind = k })
                        Text(k.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onChoose(kind) }) { Text("Use") } },
        dismissButton = { TextButton(onClick = { onChoose(null) }) { Text("Cancel") } },
    )
}
