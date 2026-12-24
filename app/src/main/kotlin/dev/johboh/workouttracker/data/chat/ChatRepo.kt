package dev.johboh.workouttracker.data.chat

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.ChatConfigDto
import dev.johboh.workouttracker.data.net.ChatDeletedDto
import dev.johboh.workouttracker.data.net.ChatDto
import dev.johboh.workouttracker.data.net.ChatsDto
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.data.sync.SyncEngine
import kotlinx.coroutines.flow.Flow

/**
 * The server's chat. Conversations live on the server, shared with the web page; nothing is
 * stored or queued here, so the chat needs a connection.
 */
class ChatRepo(private val api: ApiClient, private val client: ChatClient) {
    suspend fun config(): ApiResult<ChatConfigDto> = api.call { chatConfig() }

    /** Newest first. */
    suspend fun list(): ApiResult<ChatsDto> = api.call { chats() }

    suspend fun load(id: String): ApiResult<ChatDto> = api.call { chat(id) }

    suspend fun delete(id: String): ApiResult<ChatDeletedDto> = api.call { deleteChat(id) }

    fun send(message: String, chatId: String?, level: String?): Flow<ChatEvent> = client.send(message, chatId, level)
}

/** A workout (template) the chat created or changed, to open from the conversation. */
data class OpenLink(val id: String, val name: String)

/** What the chat needs to know about the user's workouts, after it saved one. */
interface ChatWorkouts {
    /** Each local template's server revision, by id. */
    suspend fun snapshot(): Map<String, Long?>

    /** Syncs templates, then lists those that are new or changed since [before]. */
    suspend fun syncAndDiff(before: Map<String, Long?>): List<OpenLink>
}

class SyncedChatWorkouts(private val templates: TemplateRepo, private val sync: SyncEngine) : ChatWorkouts {
    override suspend fun snapshot(): Map<String, Long?> = templates.revisions().mapValues { it.value.rev }

    override suspend fun syncAndDiff(before: Map<String, Long?>): List<OpenLink> {
        sync.run()
        return templates.revisions()
            .filter { (id, r) -> !before.containsKey(id) || before[id] != r.rev }
            .map { (id, r) -> OpenLink(id, r.name) }
            .sortedBy { it.name }
    }
}
