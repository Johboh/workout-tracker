package dev.johboh.workouttracker.ui.chat

import dev.johboh.workouttracker.data.chat.ChatClient
import dev.johboh.workouttracker.data.chat.ChatRepo
import dev.johboh.workouttracker.data.chat.ChatWorkouts
import dev.johboh.workouttracker.data.chat.OpenLink
import dev.johboh.workouttracker.data.net.ApiClient
import java.net.ServerSocket
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ChatControllerTest {
    private val server = MockWebServer()
    private lateinit var url: String
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** What the fake server answers to POST /chat, one stream per message. */
    private val streams = Collections.synchronizedList(mutableListOf<String>())
    private val posted = Collections.synchronizedList(mutableListOf<String>())
    private var config = """{"enabled": true, "model": "m", "thinking_levels": ["low","medium","high","xhigh"], "default_thinking_level": "medium"}"""
    /** GET /chats/{id} answers, in turn; the last one repeats. */
    private val loads = Collections.synchronizedList(mutableListOf<MockResponse>())

    private var savedLevel: String? = null
    private var synced = 0

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path == "/chat/config" -> json(config)
                    path == "/chat" -> {
                        posted += request.body!!.utf8()
                        MockResponse.Builder().code(200).setHeader("Content-Type", "text/event-stream").body(streams.removeAt(0)).build()
                    }
                    path == "/chats" -> json("""{"chats": [{"id": "c1", "title": "How did", "created_at": "2026-12-11T10:00:00+01:00", "updated_at": "2026-12-11T10:01:00+01:00"}]}""")
                    path.startsWith("/chats/") && request.method == "DELETE" -> json("""{"deleted": true}""")
                    path.startsWith("/chats/") -> synchronized(loads) { if (loads.size > 1) loads.removeAt(0) else loads.first() }
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() {
        scope.cancel()
        server.close()
    }

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    private fun events(vararg e: String) = e.joinToString("") { "data: $it\n\n" }

    private val workouts = object : ChatWorkouts {
        override suspend fun snapshot() = mapOf("t1" to 3L)
        override suspend fun syncAndDiff(before: Map<String, Long?>): List<OpenLink> {
            synced++
            return listOf(OpenLink("t9", "Upper-body pull"))
        }
    }

    private fun controller(base: String = url) = ChatController(
        repo = ChatRepo(ApiClient({ base }), ChatClient({ base })),
        workouts = workouts,
        savedLevel = { savedLevel },
        saveLevel = { savedLevel = it },
        scope = scope,
        reloadEveryMs = 20,
    )

    private suspend fun ChatController.until(check: (ChatState) -> Boolean): ChatState =
        withTimeout(10_000) { state.first(check) }

    private suspend fun ready(): ChatController = controller().also { c ->
        c.start()
        c.until { it.status == ChatStatus.Ready }
    }

    private suspend fun ChatController.ask(text: String): ChatState {
        setDraft(text)
        send()
        return until { !it.busy && it.lines.lastOrNull()?.streaming == false }
    }

    @Test fun `a new conversation keeps the server's id and sends it with the next message`() = runBlocking {
        val c = ready()
        assertEquals("medium", c.state.value.level)
        streams += events("""{"type":"chat","id":"c1"}""", """{"type":"text","text":"Three "}""", """{"type":"text","text":"sessions."}""", """{"type":"done"}""")
        streams += events("""{"type":"chat","id":"c1"}""", """{"type":"text","text":"Yes."}""", """{"type":"done"}""")

        val first = c.ask("How did my training go this week?")
        assertEquals("c1", first.chatId)
        assertEquals("How did my training go this week?", first.title)
        assertEquals(listOf(true, false), first.lines.map { it.user })
        assertEquals("Three sessions.", first.lines[1].text)
        assertEquals("medium", first.lines[1].level)

        c.setLevel("high")
        val second = c.ask("Really?")
        assertEquals(4, second.lines.size)
        val body = ApiClient.responseJson.parseToJsonElement(posted[1]).jsonObject
        assertEquals("c1", body["chat_id"]!!.jsonPrimitive.content)
        assertEquals("high", body["thinking_level"]!!.jsonPrimitive.content)
        assertEquals("high", savedLevel)
        assertEquals(0, synced)
    }

    @Test fun `tool labels show above the answer, and a saved workout syncs and links it`() = runBlocking {
        val c = ready()
        streams += events(
            """{"type":"chat","id":"c2"}""",
            """{"type":"tool","name":"exercise_history","label":"Looked up Pull-Up history"}""",
            """{"type":"tool","name":"save_workout","label":"Saved the workout Upper-body pull"}""",
            """{"type":"text","text":"Done."}""",
            """{"type":"done"}""",
        )
        c.ask("Create a 45-minute upper-body pull workout")
        val s = c.until { it.lines.last().links.isNotEmpty() }
        assertEquals(listOf("Looked up Pull-Up history", "Saved the workout Upper-body pull"), s.lines.last().tools)
        assertEquals(listOf(OpenLink("t9", "Upper-body pull")), s.lines.last().links)
        assertEquals(1, synced)
    }

    @Test fun `an error is shown in the conversation and sending is possible again`() = runBlocking {
        val c = ready()
        streams += events("""{"type":"chat","id":"c1"}""", """{"type":"error","message":"This chat is still answering another message."}""")
        val s = c.ask("Hi")
        assertEquals("This chat is still answering another message.", s.lines.last().error)
        c.setDraft("Again")
        assertTrue(c.state.value.canSend)
    }

    @Test fun `unreachable server - the chat is unavailable and the message is not lost`() = runBlocking {
        val c = ready()
        server.close()
        c.setDraft("How did my week go?")
        c.send()
        val s = c.until { it.status is ChatStatus.Unavailable }
        assertTrue(s.lines.isEmpty())
        assertEquals("How did my week go?", s.draft)
        assertFalse(s.busy)
    }

    @Test fun `unreachable at start - unavailable, and nothing can be sent`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val c = controller("http://127.0.0.1:$port")
        c.start()
        val s = c.until { it.status is ChatStatus.Unavailable }
        c.setDraft("Hi")
        assertFalse(c.state.value.canSend)
        assertEquals(ChatController.OFFLINE, (s.status as ChatStatus.Unavailable).message)
    }

    @Test fun `the chat turned off on the server`() = runBlocking {
        config = """{"enabled": false}"""
        val c = controller()
        c.start()
        c.until { it.status == ChatStatus.Disabled }
        Unit
    }

    @Test fun `a saved level is used when the server still offers it`() = runBlocking {
        savedLevel = "xhigh"
        assertEquals("xhigh", ready().state.value.level)
        savedLevel = "gone"
        assertEquals("medium", ready().state.value.level)
    }

    @Test fun `a dropped answer is reloaded from the server until it is there`() = runBlocking {
        val c = ready()
        streams += events("""{"type":"chat","id":"c1"}""", """{"type":"text","text":"Half"}""")
        loads += json("""{"id":"c1","title":"Hi","messages":[{"role":"user","text":"Hi"}]}""")
        loads += json("""{"id":"c1","title":"Hi","messages":[{"role":"user","text":"Hi"},{"role":"assistant","text":"Whole answer.","tools":["Looked up history"],"level":"medium"}]}""")
        c.setDraft("Hi")
        c.send()
        val s = c.until { !it.busy }
        assertEquals("Whole answer.", s.lines.last().text)
        assertEquals(listOf("Looked up history"), s.lines.last().tools)
        assertNull(s.notice)
    }

    @Test fun `open, list and delete conversations`() = runBlocking {
        val c = ready()
        loads += json("""{"id":"c1","title":"How did","messages":[{"role":"user","text":"How did"},{"role":"assistant","text":"","error":"Model error","tools":[]}]}""")
        c.refreshChats()
        assertEquals(listOf("c1"), c.until { it.chats != null }.chats!!.map { it.id })
        c.open("c1")
        val opened = c.until { !it.loading && it.lines.isNotEmpty() }
        assertEquals("c1", opened.chatId)
        assertEquals("Model error", opened.lines.last().error)

        c.delete("c1")
        val deleted = c.until { it.chats!!.isEmpty() }
        assertNull(deleted.chatId)
        assertTrue(deleted.lines.isEmpty())
    }

    @Test fun `a conversation that no longer exists`() = runBlocking {
        val c = ready()
        loads += json("""{"error": "no such chat"}""", 404)
        c.open("gone")
        val s = c.until { !it.loading }
        assertNull(s.chatId)
        assertEquals("That chat no longer exists.", s.notice)
    }
}
