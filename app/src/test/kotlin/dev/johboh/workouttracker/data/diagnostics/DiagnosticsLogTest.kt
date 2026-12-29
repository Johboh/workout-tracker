package dev.johboh.workouttracker.data.diagnostics

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.domain.model.ExerciseRef
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionFactory
import dev.johboh.workouttracker.domain.session.SessionOps
import java.io.ByteArrayInputStream
import java.io.File
import java.time.ZoneId
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticsLogTest {
    @get:Rule val tmp = TemporaryFolder()

    /** 2026-12-29 05:33:00.000 in Stockholm. */
    private var time = 1_798_518_780_000L
    private val dir by lazy { File(tmp.root, "diagnostics") }

    private fun log(partBytes: Long = 1_000_000) = LogFile(dir, { "The app 1.0" }, { time }, { ZoneId.of("Europe/Stockholm") }, partBytes)

    private fun unzipped(bytes: ByteArray): Pair<String, String> =
        ZipInputStream(ByteArrayInputStream(bytes)).use { z -> z.nextEntry!!.name to z.readBytes().decodeToString() }

    private suspend fun LogFile.text(): String = File(tmp.root, "out.zip").let { assertTrue(zip(it)); unzipped(it.readBytes()).second }

    @Test fun `off until it is turned on, and then also after a restart`() = runBlocking {
        val log = log()
        log.write("app", "nobody reads this")
        assertFalse(log.on.value)
        assertEquals(LogFile.Info(0, null), log.info())
        assertFalse("nothing to export", log.zip(File(tmp.root, "none.zip")))

        log.setOn(true)
        time += 1_234
        log.write("rower", "one\ntwo")
        assertEquals("2026-12-29 05:33:00.000 log      The app 1.0\n2026-12-29 05:33:01.234 rower    one\n    two\n", log.text())
        assertEquals(1_798_518_780_000L, log.info().since)

        val again = log()
        assertTrue(again.on.value)
        again.write("app", "still here")
        assertTrue(again.text().endsWith("app      still here\n"))
        again.setOn(false)
        again.write("app", "not any more")
        assertTrue("what was written stays, to export", again.text().endsWith("log      Turned off\n"))
        assertFalse(log().on.value)
    }

    @Test fun `the oldest part goes when it gets long`() = runBlocking {
        val log = log(partBytes = 1_000)
        log.setOn(true)
        repeat(100) { log.write("app", "line $it") }
        val text = log.text()
        assertTrue("${text.length}", text.length in 900..2_000)
        assertTrue(text.endsWith("line 99\n"))
        val lines = Regex("line (\\d+)").findAll(text).map { it.groupValues[1].toInt() }.toList()
        assertEquals("no hole in it", (lines.first()..99).toList(), lines)
    }

    @Test fun `deleted, it goes on from there`() = runBlocking {
        val log = log()
        log.setOn(true)
        log.write("app", "before")
        log.delete()
        log.write("app", "after")
        val text = log.text()
        assertFalse("before" in text)
        assertTrue("says which app it is again", "The app 1.0" in text && "after" in text)
    }

    @Test fun `the address of the server is not in it`() = runBlocking {
        val log = log()
        log.setOn(true)
        log.hidden = "gym.example.com:8443"
        log.writeNow("app", "Crashed: no route to Gym.example.com:8443/x")
        assertTrue(log.text().endsWith("no route to <server>/x\n"))
    }

    @Test fun `sent to the server as one file`() = runBlocking {
        val server = MockWebServer().apply { start() }
        val log = log()
        log.setOn(true)
        log.write("rower", "0031 00ff")
        val export = LogExport(log, ApiClient({ server.url("/").toString().trimEnd('/') }), File(tmp.root, "exports"))
        try {
            server.enqueue(MockResponse.Builder().code(200).body("""{"name": "20261229-053300-123.zip", "size": 1}""").build())
            assertEquals(LogExport.Sent.Ok("20261229-053300-123.zip"), export.send())
            val asked = server.takeRequest()
            assertEquals("POST /app/logs", "${asked.method} ${asked.target}")
            assertTrue(unzipped(asked.body!!.toByteArray()).second.endsWith("rower    0031 00ff\n"))
            assertEquals("no copy is left", 0, File(tmp.root, "exports").listFiles()!!.size)

            server.enqueue(MockResponse.Builder().code(405).body("""{"detail": "Method Not Allowed"}""").build())
            assertTrue((export.send() as LogExport.Sent.Failed).message.startsWith("Your server is too old"))
        } finally {
            server.close()
        }
        assertTrue((export.send() as LogExport.Sent.Failed).message.startsWith("The server can't be reached"))
    }

    @Test fun `what changed in a workout, in words`() {
        val row = ExerciseRef("Rowing (Machine)", listOf(Field.DistanceKM, Field.TimePer500, Field.Time))
        val a = SessionOps.addExerciseBlock(SessionFactory.empty("c", "Rowing day", 0, 72.0), row, listOf(SetValues(distanceKM = 5.0)))
        val e = a.blocks[0].exercises[0]
        assertEquals("Started \"Rowing day\", 1 sets: Rowing (Machine) #${e.id} × 1", SessionChanges.started(a))
        assertEquals(emptyList<String>(), SessionChanges.of(a, a))

        val filled = SessionOps.setFields(a, e.sets[0].id, e.fields, SetValues(distanceKM = 5.0, timePer500 = 127.0, timeSec = 1272))
        val done = SessionOps.tick(filled, e.sets[0].id, 1_000, SessionOps.TickOptions(restMs = null))
        val set = "Rowing (Machine) #${e.id}, set 1 (#${e.sets[0].id})"
        assertEquals(listOf("$set: /500m – → 2:07, time – → 21:12, done"), SessionChanges.of(a, done).filter { "set" in it })

        val more = SessionOps.addSet(done, e.id)
        assertTrue(SessionChanges.of(done, more).single().contains("set 2 (#${more.blocks[0].exercises[0].sets[1].id}): added"))

        val secret = SessionOps.setComment(a, "my knee hurts").copy(bodyweight = 81.5)
        assertEquals(listOf("Workout comment changed", "Body weight changed"), SessionChanges.of(a, secret))
        assertNull(SessionChanges.of(a, secret).find { "knee" in it || "81" in it })
    }
}
