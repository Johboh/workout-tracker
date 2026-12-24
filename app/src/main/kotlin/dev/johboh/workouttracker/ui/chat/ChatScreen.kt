package dev.johboh.workouttracker.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dev.johboh.workouttracker.data.chat.ChatRepo
import dev.johboh.workouttracker.data.chat.ChatWorkouts
import dev.johboh.workouttracker.data.net.ChatSummaryDto
import dev.johboh.workouttracker.data.settings.SettingsStore
import dev.johboh.workouttracker.ui.common.Formats
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/**
 * "Ask about your training": the server's chat, which can read the training history and create or
 * change workouts. Lives on Home, so an answer keeps arriving while another tab is shown.
 */
class ChatViewModel(repo: ChatRepo, workouts: ChatWorkouts, settings: SettingsStore) : ViewModel() {
    val chat = ChatController(
        repo = repo,
        workouts = workouts,
        savedLevel = { settings.chatLevel.first() },
        saveLevel = settings::setChatLevel,
        scope = viewModelScope,
    )

    /** The conversation list is open. */
    val showList = MutableStateFlow(false)
}

private val LEVEL_NAMES = mapOf("low" to "Low", "medium" to "Medium", "high" to "High", "xhigh" to "Extra high")

private fun levelName(level: String?) = level?.let { LEVEL_NAMES[it] ?: it.replaceFirstChar(Char::uppercase) } ?: "Default"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTopBar(vm: ChatViewModel, onOpenSettings: () -> Unit) {
    val state by vm.chat.state.collectAsStateWithLifecycle()
    TopAppBar(
        title = {
            Text(
                state.title ?: "Ask about your training",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("chat_title"),
            )
        },
        actions = {
            IconButton(
                onClick = vm.chat::newChat,
                enabled = !state.busy && (state.chatId != null || state.lines.isNotEmpty()),
                modifier = Modifier.testTag("chat_new"),
            ) { Icon(Icons.Outlined.AddComment, contentDescription = "New chat") }
            IconButton(
                onClick = { vm.showList.value = true; vm.chat.refreshChats() },
                enabled = state.status == ChatStatus.Ready,
                modifier = Modifier.testTag("chat_list"),
            ) { Icon(Icons.Outlined.Forum, contentDescription = "Conversations") }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
        },
    )
}

@Composable
fun ChatPane(vm: ChatViewModel, padding: PaddingValues, onOpenTemplate: (String) -> Unit) {
    val state by vm.chat.state.collectAsStateWithLifecycle()
    val showList by vm.showList.collectAsStateWithLifecycle()
    // Each time the chat is shown: loads the server's settings, or tries again after being offline.
    LaunchedEffect(Unit) { vm.chat.start() }

    Column(
        Modifier
            .fillMaxSize()
            .padding(padding)
            .consumeWindowInsets(padding)
            .imePadding(),
    ) {
        when (val status = state.status) {
            ChatStatus.Loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            ChatStatus.Disabled -> Unavailable(
                "The chat is off",
                "The chat is turned off on the server.",
                onRetry = vm.chat::start,
                modifier = Modifier.weight(1f),
            )
            is ChatStatus.Unavailable -> Unavailable(
                "Chat unavailable",
                status.message,
                onRetry = vm.chat::start,
                modifier = Modifier.weight(1f),
            )
            ChatStatus.Ready -> {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        state.loading && state.lines.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                        state.lines.isEmpty() -> Examples(onPick = vm.chat::setDraft)
                        else -> Conversation(state.lines, onOpenTemplate)
                    }
                }
                Composer(state, vm.chat)
            }
        }
    }

    if (showList) {
        ChatList(
            state = state,
            onOpen = { vm.chat.open(it); vm.showList.value = false },
            onNew = { vm.chat.newChat(); vm.showList.value = false },
            onDelete = vm.chat::delete,
            onDismiss = { vm.showList.value = false },
        )
    }
}

@Composable
private fun Unavailable(title: String, message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(32.dp).testTag("chat_unavailable"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.CloudOff, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onRetry, modifier = Modifier.testTag("chat_retry")) { Text("Try again") }
    }
}

@Composable
private fun Examples(onPick: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
    ) {
        Text(
            "Ask about progress, records, stats, muscle split and exercise ideas. It can also create or change " +
                "your workouts. Conversations are shared with the web page.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(4.dp))
        ChatController.EXAMPLES.forEachIndexed { i, example ->
            OutlinedCard(onClick = { onPick(example) }, modifier = Modifier.fillMaxWidth().testTag("chat_example_$i")) {
                Text(example, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
        }
    }
}

@Composable
private fun Conversation(lines: List<ChatLine>, onOpenTemplate: (String) -> Unit) {
    val list = rememberLazyListState()
    // Newest at the bottom, and a growing answer stays in view while the list is at the bottom.
    LazyColumn(
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().testTag("chat_messages"),
    ) {
        itemsIndexed(lines.asReversed(), key = { i, _ -> lines.size - 1 - i }) { _, line ->
            if (line.user) UserMessage(line.text) else Answer(line, onOpenTemplate)
        }
    }
    LaunchedEffect(lines.size) { list.animateScrollToItem(0) }
}

@Composable
private fun UserMessage(text: String) {
    Row(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalArrangement = Arrangement.End) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
        ) {
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Answer(line: ChatLine, onOpenTemplate: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().testTag("chat_answer"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        line.tools.forEach { label ->
            Text("↳ $label", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
        }
        if (line.streaming && line.text.isEmpty()) Thinking()
        if (line.text.isNotEmpty()) {
            SelectionContainer { MarkdownText(line.text) }
        }
        line.error?.let { error ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(18.dp), tint = scheme.error)
                Text(error, style = MaterialTheme.typography.bodyMedium, color = scheme.error, modifier = Modifier.testTag("chat_error"))
            }
        }
        if (line.links.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.links.forEach { link ->
                    AssistChip(
                        onClick = { onOpenTemplate(link.id) },
                        label = { Text("Open ${link.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(AssistChipDefaults.IconSize)) },
                        modifier = Modifier.widthIn(max = 320.dp).testTag("chat_open_workout"),
                    )
                }
            }
        }
    }
}

/** "Thinking… 12 s" until the first words of the answer arrive. */
@Composable
private fun Thinking() {
    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        val start = System.currentTimeMillis()
        while (true) {
            seconds = (System.currentTimeMillis() - start) / 1000
            delay(1000)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            "Thinking… $seconds s",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("chat_thinking"),
        )
    }
}

@Composable
private fun Composer(state: ChatState, chat: ChatController) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            state.notice?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp).testTag("chat_notice"),
                )
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = chat::setDraft,
                    placeholder = { Text("Ask about your training") },
                    maxLines = 6,
                    modifier = Modifier.weight(1f).testTag("chat_input"),
                )
                FilledIconButton(
                    onClick = chat::send,
                    enabled = state.canSend,
                    modifier = Modifier.padding(bottom = 4.dp).size(48.dp).testTag("chat_send"),
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
            }
            if (state.levels.isNotEmpty()) LevelPicker(state, chat::setLevel)
        }
    }
}

@Composable
private fun LevelPicker(state: ChatState, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, modifier = Modifier.testTag("chat_level")) {
            Icon(Icons.Outlined.Psychology, null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Thinking: ${levelName(state.level)}", style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            state.levels.forEach { level ->
                DropdownMenuItem(
                    text = { Text(levelName(level) + if (level == state.level) "  ✓" else "") },
                    onClick = { onPick(level); open = false },
                    modifier = Modifier.testTag("chat_level_$level"),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
private fun ChatList(
    state: ChatState,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        // A sheet is its own window: its test tags must be exposed again for UI tests.
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).semantics { testTagsAsResourceId = true }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Conversations", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = onNew, enabled = !state.busy, modifier = Modifier.testTag("chat_list_new")) {
                    Icon(Icons.Outlined.AddComment, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("New chat")
                }
            }
            state.chatsError?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            }
            val chats = state.chats
            when {
                chats == null && state.chatsError == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                chats.isNullOrEmpty() -> Text(
                    "No conversations yet.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                )
                else -> LazyColumn {
                    items(chats, key = { it.id }) { c -> ChatRow(c, current = c.id == state.chatId, enabled = !state.busy, onOpen, onDelete = { deleting = c.id }) }
                }
            }
        }
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this conversation?") },
            text = { Text("It is deleted on the server, so also from the web page.") },
            confirmButton = {
                TextButton(onClick = { onDelete(id); deleting = null }, modifier = Modifier.testTag("chat_delete_confirm")) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ChatRow(c: ChatSummaryDto, current: Boolean, enabled: Boolean, onOpen: (String) -> Unit, onDelete: () -> Unit) {
    val updated = Formats.isoMs(c.updatedAt ?: c.createdAt)?.let(Formats::whenShort)
    ListItem(
        headlineContent = {
            Text(
                c.title.ifBlank { "Untitled" },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = updated?.let { { Text(it) } },
        trailingContent = {
            IconButton(onClick = onDelete, modifier = Modifier.testTag("chat_delete_${c.id}")) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete")
            }
        },
        modifier = Modifier.clickable(enabled = enabled) { onOpen(c.id) }.testTag("chat_row_${c.id}"),
    )
}
