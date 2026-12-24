package dev.johboh.workouttracker.data.chat

import dev.johboh.workouttracker.data.net.ApiClient
import java.net.ServerSocket
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ChatClientTest {
    private val server = MockWebServer()
    private lateinit var url: String

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() = server.close()

    private fun stream(vararg events: String) = server.enqueue(
        MockResponse.Builder()
            .code(200)
            .setHeader("Content-Type", "text/event-stream")
            .body(events.joinToString("") { "data: $it\n\n" })
            .build(),
    )

    @Test fun `events arrive in order and the request carries message, chat id and level`() = runBlocking {
        stream(
            """{"type": "chat", "id": "c1"}""",
            """{"type": "tool", "name": "exercise_history", "label": "Looked up Romanian Deadlift history"}""",
            """{"type": "text", "text": "You went from **70**"}""",
            """{"type": "text", "text": " to 80 kg."}""",
            """{"type": "done"}""",
        )
        val events = ChatClient({ url }).send("How is my RDL?", null, "high").toList()
        assertEquals(
            listOf(
                ChatEvent.Started("c1"),
                ChatEvent.Tool("exercise_history", "Looked up Romanian Deadlift history"),
                ChatEvent.Text("You went from **70**"),
                ChatEvent.Text(" to 80 kg."),
                ChatEvent.Done,
            ),
            events,
        )
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/chat", request.url.encodedPath)
        val body = ApiClient.responseJson.parseToJsonElement(request.body!!.utf8()).jsonObject
        assertEquals("How is my RDL?", body["message"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, body["chat_id"])
        assertEquals("high", body["thinking_level"]!!.jsonPrimitive.content)
    }

    @Test fun `an error event ends the stream`() = runBlocking {
        stream("""{"type": "chat", "id": "c1"}""", """{"type": "error", "message": "This chat is still answering another message."}""")
        val events = ChatClient({ url }).send("Hi", "c1", null).toList()
        assertEquals(ChatEvent.Failed("This chat is still answering another message."), events.last())
        val body = ApiClient.responseJson.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
        assertEquals("c1", body["chat_id"]!!.jsonPrimitive.content)
        assertFalse(body.containsKey("thinking_level"))
    }

    @Test fun `an HTTP error becomes a failed event with the server's message`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).body("""{"error": "That chat no longer exists."}""").build())
        assertEquals(listOf(ChatEvent.Failed("That chat no longer exists.")), ChatClient({ url }).send("Hi", "gone", null).toList())
    }

    @Test fun `a stream that stops before done is a lost connection after the start`() = runBlocking {
        stream("""{"type": "chat", "id": "c1"}""", """{"type": "text", "text": "Half"}""")
        // Slower than the stream: what was read before it stopped still arrives, and first.
        val got = mutableListOf<ChatEvent>()
        try {
            ChatClient({ url }).send("Hi", null, null).collect {
                kotlinx.coroutines.delay(100)
                got += it
            }
            fail("expected ChatConnectionLost")
        } catch (e: ChatConnectionLost) {
            assertTrue(e.started)
        }
        assertEquals(listOf(ChatEvent.Started("c1"), ChatEvent.Text("Half")), got)
    }

    @Test fun `no server is a lost connection before the start`() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        try {
            ChatClient({ "http://127.0.0.1:$port" }).send("Hi", null, null).toList()
            fail("expected ChatConnectionLost")
        } catch (e: ChatConnectionLost) {
            assertFalse(e.started)
        }
    }

    @Test fun `parse ignores other lines and unknown types`() {
        assertNull(ChatEvent.parse(""))
        assertNull(ChatEvent.parse(": keep-alive"))
        assertNull(ChatEvent.parse("event: message"))
        assertNull(ChatEvent.parse("""data: {"type": "usage", "tokens": 12}"""))
        assertNull(ChatEvent.parse("data: not json"))
        assertEquals(ChatEvent.Tool("save_workout", "save_workout"), ChatEvent.parse("""data: {"type":"tool","name":"save_workout"}"""))
        assertEquals(ChatEvent.Text(" a\nb"), ChatEvent.parse("""data:{"type":"text","text":" a\nb"}"""))
    }
}
