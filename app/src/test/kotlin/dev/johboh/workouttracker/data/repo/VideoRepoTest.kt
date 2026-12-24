package dev.johboh.workouttracker.data.repo

import dev.johboh.workouttracker.data.media.MediaCache
import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.net.ExercisesDto
import dev.johboh.workouttracker.data.net.MediaDto
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProvidedVideosTest {
    @Test fun `the server's videos are read, in its order and with their names`() {
        val json = """{"count":1,"exercises":[{"name":"Cat/Cow","media":[
            {"source":"provided","label":"Provided","kind":"video","name":"Side view","url":"/media/provided/Cat-Cow/Side%20view.mp4?v=1a-5","bytes":5},
            {"source":"provided","label":"Provided","kind":"video_woman","name":"Female","url":"/media/provided/Cat-Cow/Female.mp4?v=1a-6","bytes":6}]}]}"""
        val media = ApiClient.responseJson.decodeFromString(ExercisesDto.serializer(), json).exercises.single().media.provided()
        assertEquals(listOf("Side view", "Female"), media.map { it.variant })
        // The version stays in the address: a replaced file is another one to the phone's cache.
        assertEquals("https://example.org/media/provided/Cat-Cow/Side%20view.mp4?v=1a-5", MediaCache.url("https://example.org/", media[0].url!!))
    }

    @Test fun `a copy from before still shows, without the videos of another site`() {
        val old = listOf(
            MediaDto("video", "/media/exercise_videos/1.mp4"),
            MediaDto("video_woman", "/media/exercise_videos/1_woman.mp4"),
            MediaDto("video", "https://example.com/video.mp4"),
            MediaDto("video"),
        )
        assertEquals(listOf("Male", "Female"), old.provided().map { it.variant })
    }
}

/** The report, against a fake server. */
class VideoRepoTest {
    private val server = MockWebServer()
    private lateinit var url: String

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() = server.close()

    /** Cat/Cow is in the library with its id; the others are not, so their names are used. */
    private val ids = mapOf("Cat/Cow" to "1699284472492")

    private fun repo() = VideoRepo(ApiClient({ url })) { ApiClient.exerciseSegment(ids[it], it) }

    @Test fun `a report sends the video and the note or null, with the exercise's id in the path`() = runTest {
        server.enqueue(MockResponse.Builder().code(200).body("""{"reported":true,"hidden":false}""").build())
        assertTrue(repo().report("Cat/Cow", "/media/provided/Cat-Cow/video.mp4?v=1", "  shows a lunge ") is ApiResult.Ok)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/exercises/1699284472492/video/report", req.target)
        assertEquals("""{"url":"/media/provided/Cat-Cow/video.mp4?v=1","comment":"shows a lunge"}""", req.body!!.utf8())
    }

    @Test fun `without an id the name is one escaped segment, and a refusal is told`() = runTest {
        assertEquals("Cat%2FCow", ApiClient.exerciseSegment(null, "Cat/Cow"))
        assertEquals("Cat%2FCow", ApiClient.exerciseSegment("", "Cat/Cow"))
        server.enqueue(MockResponse.Builder().code(404).body("""{"error":"no such exercise"}""").build())
        assertTrue(repo().report("Clean & Press", null, "") is ApiResult.HttpError)
        val req = server.takeRequest()
        assertEquals("/exercises/Clean%20&%20Press/video/report", req.target)
        assertEquals("""{"url":null,"comment":null}""", req.body!!.utf8())
    }
}
