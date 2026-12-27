package dev.johboh.workouttracker.ui.templates

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.johboh.workouttracker.container
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.SuggestionDto
import dev.johboh.workouttracker.data.repo.HistoryRepo
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.sync.SyncScheduler
import dev.johboh.workouttracker.domain.format.BlockInference
import dev.johboh.workouttracker.domain.template.TemplateValidator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ImportState(
    val loading: Boolean = true,
    val error: String? = null,
    val suggestions: List<SuggestionDto> = emptyList(),
    val chosen: Set<String> = emptySet(),
    val importing: Boolean = false,
    val done: Int? = null,
)

/** First run: turn workouts logged before into saved workouts (`/templates/from-history`, or the same from the phone). */
class ImportViewModel(
    private val api: ApiClient,
    private val templates: TemplateRepo,
    private val scheduler: SyncScheduler,
    private val history: HistoryRepo,
    private val hasServer: suspend () -> Boolean,
) : ViewModel() {
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state

    init { load() }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            if (!hasServer()) {
                val own = history.latestByName().map { (name, entries) -> BlockInference.toTemplate(name, entries).let { SuggestionDto(name = name, blocks = it.blocks) } }
                _state.update { it.copy(loading = false, suggestions = own.sortedBy { s -> s.name.lowercase() }) }
                return@launch
            }
            when (val r = api.call { suggestions() }) {
                is ApiResult.Ok -> _state.update { it.copy(loading = false, suggestions = r.value.templates.sortedBy { s -> s.name.lowercase() }) }
                is ApiResult.Offline -> _state.update { it.copy(loading = false, error = "Can't reach the server. Check the connection and try again.") }
                is ApiResult.HttpError -> _state.update { it.copy(loading = false, error = r.message) }
            }
        }
    }

    fun toggle(name: String) = _state.update { s -> s.copy(chosen = if (name in s.chosen) s.chosen - name else s.chosen + name) }

    fun all() = _state.update { s -> s.copy(chosen = if (s.chosen.size == s.suggestions.size) emptySet() else s.suggestions.map { it.name }.toSet()) }

    fun import() {
        val s = _state.value
        _state.update { it.copy(importing = true) }
        viewModelScope.launch {
            var n = 0
            for (sug in s.suggestions.filter { it.name in s.chosen }) {
                val t = sug.template()
                if (TemplateValidator.validate(t).isNotEmpty()) continue
                templates.save(null, t)
                n++
            }
            scheduler.request()
            _state.update { it.copy(importing = false, done = n) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportTemplatesScreen(onDone: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: ImportViewModel = viewModel {
        val c = context.container
        ImportViewModel(c.api, c.templates, c.syncScheduler, c.history) { c.settings.hasServer.first() }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done != null) onDone() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import your workouts") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (state.suggestions.isNotEmpty()) TextButton(onClick = vm::all) { Text("All") } },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = vm::import,
                    enabled = state.chosen.isNotEmpty() && !state.importing,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("import_confirm"),
                ) { Text(if (state.chosen.isEmpty()) "Pick workouts to import" else "Import ${state.chosen.size}") }
            }
        },
    ) { padding ->
        when {
            state.loading -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            state.error != null -> Column(Modifier.padding(padding).padding(24.dp)) {
                Text(state.error!!, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = vm::load) { Text("Try again") }
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                item {
                    Text(
                        "Each is built from the latest time you did that workout. Pick the ones to keep; you can edit them afterwards.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                items(state.suggestions, key = { it.name }) { s ->
                    val on = s.name in state.chosen
                    ListItem(
                        headlineContent = { Text(s.name) },
                        supportingContent = { Text(listOfNotNull(s.fromDate?.let { "Last done $it" }, summary(s.template())).joinToString(" · ")) },
                        leadingContent = { Checkbox(checked = on, onCheckedChange = null) },
                        modifier = Modifier.toggleable(value = on, onValueChange = { vm.toggle(s.name) }).testTag("suggestion_${s.name}"),
                    )
                }
            }
        }
    }
}
