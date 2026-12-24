package dev.johboh.workouttracker.data.chat

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.LiveServer
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * The chat on the live server. Every message starts with "TEST", so its conversation's title
 * does too, and every conversation and workout made here is deleted at the end, whatever happens.
 * Opt-in: -Plive=true.
 */
class LiveChatTest {
    private val api = ApiClient({ LiveServer.url })
    private val chat = ChatRepo(api, ChatClient({ LiveServer.url }))

    @Before fun optIn() = assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")

    private fun <T> ok(r: ApiResult<T>): T = (r as? ApiResult.Ok)?.value ?: error("expected Ok, got $r")

    @Test fun askContinueReadAndDelete() = runBlocking {
        val config = ok(chat.config())
        assertTrue(config.enabled)
        assertTrue(config.defaultThinkingLevel in config.thinkingLevels)

        var id: String? = null
        try {
            val first = chat.send(
                "TEST from the app's live test: how many workouts did I log in November 2026? " +
                    "Answer in one short sentence. Do not create or change anything.",
                null,
                "low",
            ).toList()
            id = (first.first() as ChatEvent.Started).id
            assertEquals(ChatEvent.Done, first.last())
            assertTrue(first.filterIsInstance<ChatEvent.Text>().joinToString("") { it.text }.isNotBlank())

            val second = chat.send("TEST follow-up: reply with just the word OK.", id, "low").toList()
            assertEquals(ChatEvent.Started(id), second.first())
            assertEquals(ChatEvent.Done, second.last())

            val listed = ok(chat.list()).chats.single { it.id == id }
            assertTrue(listed.title, listed.title.startsWith("TEST"))
            val stored = ok(chat.load(id))
            assertEquals(listOf("user", "assistant", "user", "assistant"), stored.messages.map { it.role })
            assertEquals("low", stored.messages[1].level)
        } finally {
            id?.let { assertTrue(ok(chat.delete(it)).deleted) }
        }
        val gone = chat.load(id!!)
        assertTrue("deleted chat still there: $gone", gone is ApiResult.HttpError && gone.code == 404)
    }

    @Test fun aWorkoutSavedInChatAppearsInTheTemplates() = runBlocking {
        val name = "TEST chat pull"
        val before = ok(api.call { templates() }).templates.associate { it.id to it.rev }
        var id: String? = null
        try {
            val events = chat.send(
                "TEST from the app's live test: create a new workout named exactly '$name' with one exercise, " +
                    "Pull-Up, 3 sets of 5 reps. Do not change or delete any other workout.",
                null,
                "low",
            ).toList()
            id = (events.first() as ChatEvent.Started).id
            assertEquals(ChatEvent.Done, events.last())
            assertTrue("no save_workout in $events", events.any { it is ChatEvent.Tool && it.name == ChatEvent.SAVE_WORKOUT })

            val after = ok(api.call { templates() }).templates
            assertEquals(1, after.count { it.name == name })
            // Nothing else was touched.
            after.filter { it.name != name }.forEach { assertEquals("template ${it.name}", before[it.id], it.rev) }
        } finally {
            ok(api.call { templates() }).templates
                .filter { it.name?.startsWith("TEST chat") == true }
                .forEach { ok(api.call { deleteTemplate(it.id) }) }
            id?.let { ok(chat.delete(it)) }
        }
    }
}
