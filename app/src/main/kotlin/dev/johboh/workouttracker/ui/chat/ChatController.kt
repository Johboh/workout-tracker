package dev.johboh.workouttracker.ui.chat

import dev.johboh.workouttracker.data.chat.ChatConnectionLost
import dev.johboh.workouttracker.data.chat.ChatEvent
import dev.johboh.workouttracker.data.chat.ChatRepo
import dev.johboh.workouttracker.data.chat.ChatWorkouts
import dev.johboh.workouttracker.data.chat.OpenLink
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.ChatDto
import dev.johboh.workouttracker.data.net.ChatSummaryDto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One message of a conversation as shown. */
data class ChatLine(
    val user: Boolean,
    val text: String,
    /** What the server looked up or changed for this answer, in order. */
    val tools: List<String> = emptyList(),
    val error: String? = null,
    val level: String? = null,
    /** Workouts this answer created or changed. */
    val links: List<OpenLink> = emptyList(),
    /** The answer is still arriving. */
    val streaming: Boolean = false,
)

sealed interface ChatStatus {
    data object Loading : ChatStatus
    data object Ready : ChatStatus
    data object Disabled : ChatStatus
    data class Unavailable(val message: String) : ChatStatus
}

data class ChatState(
    val status: ChatStatus = ChatStatus.Loading,
    val levels: List<String> = emptyList(),
    val level: String? = null,
    /** Null for a new conversation, until the server names it. */
    val chatId: String? = null,
    val title: String? = null,
    val lines: List<ChatLine> = emptyList(),
    val draft: String = "",
    /** An answer is on its way (or being reloaded after a dropped connection): no sending. */
    val busy: Boolean = false,
    /** A conversation is being opened. */
    val loading: Boolean = false,
    /** One line about the connection, shown above the message field. */
    val notice: String? = null,
    /** The conversation list; null until loaded. */
    val chats: List<ChatSummaryDto>? = null,
    val chatsError: String? = null,
) {
    val canSend: Boolean get() = status == ChatStatus.Ready && !busy && !loading && draft.isNotBlank()
}

/**
 * The chat screen's logic, apart from Android so it can be tested: one conversation at a time,
 * one answer at a time. Nothing is queued: offline, the chat is unavailable.
 */
class ChatController(
    private val repo: ChatRepo,
    private val workouts: ChatWorkouts,
    private val savedLevel: suspend () -> String?,
    private val saveLevel: suspend (String) -> Unit,
    private val scope: CoroutineScope,
    private val reloadEveryMs: Long = 5_000,
    private val reloadTries: Int = 36,
) {
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private var configJob: Job? = null
    private var job: Job? = null

    /** Loads the server's chat settings, unless already loaded. Called each time the chat is shown. */
    fun start() {
        if (_state.value.status == ChatStatus.Ready || configJob?.isActive == true) return
        _state.update { it.copy(status = ChatStatus.Loading) }
        configJob = scope.launch {
            when (val r = repo.config()) {
                is ApiResult.Ok -> {
                    val c = r.value
                    if (!c.enabled) {
                        _state.update { it.copy(status = ChatStatus.Disabled) }
                        return@launch
                    }
                    val saved = savedLevel()
                    val level = saved?.takeIf { it in c.thinkingLevels }
                        ?: c.defaultThinkingLevel
                        ?: c.thinkingLevels.firstOrNull()
                    _state.update { it.copy(status = ChatStatus.Ready, levels = c.thinkingLevels, level = level, notice = null) }
                }
                is ApiResult.Offline -> _state.update { it.copy(status = ChatStatus.Unavailable(OFFLINE)) }
                is ApiResult.HttpError -> _state.update { it.copy(status = ChatStatus.Unavailable("The chat is unavailable (${r.message}).")) }
            }
        }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text) }

    fun setLevel(level: String) {
        _state.update { it.copy(level = level) }
        scope.launch { saveLevel(level) }
    }

    fun send() {
        val s = _state.value
        if (!s.canSend) return
        val text = s.draft.trim()
        _state.update {
            it.copy(
                draft = "",
                busy = true,
                notice = null,
                lines = it.lines + ChatLine(user = true, text = text) + ChatLine(user = false, text = "", level = s.level, streaming = true),
            )
        }
        job = scope.launch {
            val before = workouts.snapshot()
            var saved = false
            var chatId = s.chatId
            try {
                repo.send(text, s.chatId, s.level).collect { e ->
                    when (e) {
                        is ChatEvent.Started -> {
                            chatId = e.id
                            _state.update { it.copy(chatId = e.id, title = it.title ?: text.take(TITLE_LENGTH)) }
                        }
                        is ChatEvent.Tool -> {
                            if (e.name == ChatEvent.SAVE_WORKOUT) saved = true
                            updateAnswer { it.copy(tools = it.tools + e.label) }
                        }
                        is ChatEvent.Text -> updateAnswer { it.copy(text = it.text + e.text) }
                        ChatEvent.Done -> updateAnswer { it.copy(streaming = false) }
                        is ChatEvent.Failed -> updateAnswer { it.copy(streaming = false, error = e.message) }
                    }
                }
            } catch (e: ChatConnectionLost) {
                val id = chatId
                if (!e.started || id == null) {
                    // It never reached the server: take the message back, and show the chat as unavailable.
                    _state.update {
                        it.copy(lines = it.lines.dropLast(2), draft = text, busy = false, status = ChatStatus.Unavailable(OFFLINE))
                    }
                    return@launch
                }
                updateAnswer { it.copy(streaming = false) }
                reloadUntilAnswered(id)
            } finally {
                _state.update { it.copy(busy = false) }
            }
            if (saved) {
                val links = workouts.syncAndDiff(before)
                if (links.isNotEmpty() && _state.value.chatId == chatId) updateAnswer { it.copy(links = links) }
            }
        }
    }

    /** The connection dropped mid-answer: the server goes on and saves the answer, so fetch it. */
    private suspend fun reloadUntilAnswered(id: String) {
        _state.update { it.copy(notice = "The connection dropped. Reloading the conversation…") }
        repeat(reloadTries) {
            when (val r = repo.load(id)) {
                is ApiResult.Ok -> {
                    show(r.value)
                    if (r.value.messages.lastOrNull()?.role == "assistant") {
                        _state.update { it.copy(notice = null) }
                        return
                    }
                    _state.update { it.copy(notice = "Waiting for the answer…") }
                }
                is ApiResult.HttpError -> if (r.code == 404) {
                    _state.update { it.copy(notice = "That chat no longer exists.") }
                    return
                }
                is ApiResult.Offline -> _state.update { it.copy(notice = "The connection dropped. Reloading when the server is back…") }
            }
            delay(reloadEveryMs)
        }
        _state.update { it.copy(notice = "Could not reload the answer. Open the conversation again later.") }
    }

    fun newChat() {
        if (_state.value.busy) return
        job?.cancel()
        _state.update { it.copy(chatId = null, title = null, lines = emptyList(), notice = null, loading = false) }
    }

    fun open(id: String) {
        if (_state.value.busy) return
        job?.cancel()
        _state.update { it.copy(chatId = id, title = it.chats?.firstOrNull { c -> c.id == id }?.title, lines = emptyList(), loading = true, notice = null) }
        job = scope.launch {
            when (val r = repo.load(id)) {
                is ApiResult.Ok -> show(r.value)
                is ApiResult.Offline -> _state.update { it.copy(notice = OFFLINE) }
                is ApiResult.HttpError -> {
                    _state.update { it.copy(chatId = null, title = null, notice = if (r.code == 404) "That chat no longer exists." else r.message) }
                    refreshChats()
                }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    fun refreshChats() {
        scope.launch {
            when (val r = repo.list()) {
                is ApiResult.Ok -> _state.update { it.copy(chats = r.value.chats, chatsError = null) }
                is ApiResult.Offline -> _state.update { it.copy(chatsError = OFFLINE) }
                is ApiResult.HttpError -> _state.update { it.copy(chatsError = r.message) }
            }
        }
    }

    fun delete(id: String) {
        scope.launch {
            when (val r = repo.delete(id)) {
                is ApiResult.Ok -> {
                    if (_state.value.chatId == id && !_state.value.busy) job?.cancel()
                    _state.update { s ->
                        val listed = s.copy(chats = s.chats?.filterNot { c -> c.id == id }, chatsError = null)
                        // The open conversation is gone: start a new one, in the same step.
                        if (s.chatId == id && !s.busy) listed.copy(chatId = null, title = null, lines = emptyList(), notice = null, loading = false) else listed
                    }
                }
                is ApiResult.Offline -> _state.update { it.copy(chatsError = OFFLINE) }
                is ApiResult.HttpError -> _state.update { it.copy(chatsError = r.message) }
            }
        }
    }

    private fun show(chat: ChatDto) = _state.update { s ->
        s.copy(
            chatId = chat.id,
            title = chat.title.ifBlank { null },
            lines = chat.messages.map { m ->
                ChatLine(user = m.role == "user", text = m.text, tools = m.tools, error = m.error, level = m.level)
            },
        )
    }

    /** Changes the answer being written: the last line. */
    private fun updateAnswer(change: (ChatLine) -> ChatLine) = _state.update { s ->
        val last = s.lines.lastOrNull()
        if (last == null || last.user) s else s.copy(lines = s.lines.dropLast(1) + change(last))
    }

    companion object {
        const val OFFLINE = "Can't reach the server. The chat needs a connection to it."
        private const val TITLE_LENGTH = 60

        /** Shown on an empty conversation; tapping one puts it in the message field. */
        val EXAMPLES = listOf(
            "How did my training go this week?",
            "How has my Romanian Deadlift progressed?",
            "Create a 45-minute upper-body pull workout",
            "Which exercises have stalled lately?",
        )
    }
}
