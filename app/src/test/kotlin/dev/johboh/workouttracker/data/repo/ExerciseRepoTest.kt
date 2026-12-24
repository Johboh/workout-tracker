package dev.johboh.workouttracker.data.repo

import android.app.Application
import dev.johboh.workouttracker.TestData
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.kinds.KindGuesser
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.HowLogged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ExerciseRepoTest {
    private val db = TestData.memDb()
    private val repo = ExerciseRepo(db, TestData.FakeClock())

    @After fun close() = db.close()

    private val bench = ExerciseDto("Bench Press", "strength", fields = listOf("weight", "reps"), volumeFactor = 1)
    private val curl = ExerciseDto("Dumbbell Curl", "strength", fields = listOf("weight", "reps"), volumeFactor = 2)
    private val airSquat = ExerciseDto("Air Squat", "strength", fields = null)

    @Test fun `a refresh replaces the library`() = runTest {
        repo.replaceLibrary(listOf(bench, curl, airSquat))
        assertEquals(3, repo.count())
        repo.replaceLibrary(listOf(bench))
        assertEquals(1, repo.count())
    }

    @Test fun `the user's fields survive a refresh until the server knows the exercise's fields`() = runTest {
        repo.replaceLibrary(listOf(bench, airSquat))
        repo.setFields("Air Squat", listOf(Field.Reps, Field.Bodyweight))

        repo.replaceLibrary(listOf(bench, airSquat))
        assertEquals(listOf(Field.Bodyweight, Field.Reps), repo.lookup().ref("Air Squat").fields)

        // Logged once elsewhere: the server's fields win and the override goes.
        repo.replaceLibrary(listOf(bench, airSquat.copy(fields = listOf("bodyweight", "extraWeight", "reps"))))
        assertEquals(listOf(Field.Bodyweight, Field.ExtraWeight, Field.Reps), repo.lookup().ref("Air Squat").fields)
        assertEquals(emptyList<Any>(), db.exercises().overrides())
    }

    @Test fun `the logged columns win, unless the user edited the fields on the web page`() = runTest {
        val plank = ExerciseDto("Plank", type = "strength", fields = listOf("time", "extraWeight"), loggedFields = listOf("time"))
        repo.replaceLibrary(listOf(plank))
        assertEquals(listOf(Field.Time), repo.lookup().ref("Plank").fields)
        val edited = plank.copy(edited = mapOf("fields" to kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive("time")))))
        repo.replaceLibrary(listOf(edited))
        assertEquals(listOf(Field.ExtraWeight, Field.Time).sorted(), repo.lookup().ref("Plank").fields.sorted())
    }

    @Test fun `lookup takes server fields and volume factor, else a guess`() = runTest {
        repo.replaceLibrary(listOf(bench, curl, airSquat))
        val lookup = repo.lookup()
        assertEquals(listOf(Field.Weight, Field.Reps), lookup.ref("Bench Press").fields)
        assertEquals(2, lookup.ref("Dumbbell Curl").volumeFactor)
        assertEquals(KindGuesser.fields("Air Squat", "strength", null, null), lookup.ref("Air Squat").fields)
        assertEquals(KindGuesser.fields("TEST Unknown", null, null, null), lookup.ref("TEST Unknown").fields)
        assertEquals(1, lookup.ref("TEST Unknown").volumeFactor)
    }

    @Test fun `how an exercise is logged comes from the library, and only unusual ones are listed`() = runTest {
        val json = """{"count": 3, "exercises": [
            {"name": "Dumbbell Bulgarian Split Squat", "equipment": "dumbbell", "single_arm": true,
             "per_side": true, "per_hand": true, "bar_kg": null, "note": "Back foot on the low bench", "volume_factor": 4,
             "edited": {"per_hand": false}},
            {"name": "EZ Bar Curl", "equipment": "barbell", "per_side": false, "per_hand": false, "bar_kg": 10},
            {"name": "Lat Pulldown", "equipment": "cable", "per_side": false, "per_hand": false, "bar_kg": null, "note": " "},
            {"name": "Incline Dumbbell Press", "equipment": "dumbbell", "per_hand": true, "setup": ["incline"]},
            {"name": "Incline Bench Press", "equipment": "barbell", "bar_kg": 20, "setup": ["incline"]},
            {"name": "Decline Bench Sit-Up", "equipment": "bodyweight", "setup": ["incline"]}]}"""
        val list = dev.johboh.workouttracker.data.net.ApiClient.responseJson
            .decodeFromString(dev.johboh.workouttracker.data.net.ExercisesDto.serializer(), json).exercises
        repo.replaceLibrary(list)

        val how = repo.observeHowLogged().first()
        assertEquals(setOf("Dumbbell Bulgarian Split Squat", "EZ Bar Curl", "Incline Dumbbell Press", "Incline Bench Press", "Decline Bench Sit-Up"), how.keys)
        assertEquals(HowLogged(perHand = true, setup = listOf("incline")), how["Incline Dumbbell Press"])
        assertEquals(true, how["Decline Bench Sit-Up"]!!.incline)
        assertEquals(false, how["EZ Bar Curl"]!!.incline)
        assertEquals(HowLogged(perSide = true, perHand = true), how["Dumbbell Bulgarian Split Squat"])
        assertEquals(10.0, how["EZ Bar Curl"]!!.barKg)
        assertEquals("Back foot on the low bench", repo.get("Dumbbell Bulgarian Split Squat")!!.note)
        assertEquals(null, repo.get("Lat Pulldown")!!.note) // a blank note is no note
    }

    @Test fun `one exercise fetched from the server updates the copy here`() = runTest {
        repo.replaceLibrary(listOf(curl))
        repo.refreshOne(curl.copy(perHand = true, note = "Slow on the way down"))
        assertEquals(HowLogged(perHand = true), repo.get("Dumbbell Curl")!!.howLogged)
        assertEquals("Slow on the way down", repo.get("Dumbbell Curl")!!.note)
        // One the library does not have is not added on its own.
        repo.refreshOne(bench)
        assertEquals(null, repo.get("Bench Press"))
    }

    @Test fun `the steps and the comment are kept for the info screen`() = runTest {
        val json = """{"count": 1, "exercises": [{"name": "Squat", "steps": ["Stand tall.", "Squat down."],
            "comment": {"en": "Go deep."}, "description": {"en": "for older apps"}}]}"""
        val list = dev.johboh.workouttracker.data.net.ApiClient.responseJson
            .decodeFromString(dev.johboh.workouttracker.data.net.ExercisesDto.serializer(), json).exercises
        repo.replaceLibrary(list)
        val details = repo.details(repo.get("Squat")!!)
        assertEquals(listOf("Stand tall.", "Squat down."), details.steps)
        assertEquals("Go deep.", details.comment?.en)
    }

    @Test fun `what an older version of the app saved can still be read`() = runTest {
        repo.replaceLibrary(listOf(curl))
        val old = """{"primaryMuscles":["Biceps"],"description":{"en":"One.\nTwo.","sv":"Ett."},"comment":{"en":"Slow.","sv":"Sakta."}}"""
        val details = repo.details(repo.get(curl.name)!!.copy(details = old))
        assertEquals(listOf("Biceps"), details.primaryMuscles)
        assertEquals(emptyList<String>(), details.steps)           // until the next sync
        assertEquals("Slow.", details.comment?.en)
    }

    @Test fun `YouTube links from the server are kept for the info screen`() = runTest {
        val json = """{"count": 1, "exercises": [{"name": "Weighted Hollow Tuck", "id": "custom-363379aca868",
            "youtube": [{"id": "7_NIi67Q7Ok", "url": "https://www.youtube.com/watch?v=7_NIi67Q7Ok",
                         "title": "Weighted Hollow Tuck", "author": "Royale Fitness", "thumb": "/media/youtube/7_NIi67Q7Ok.jpg"},
                        {"id": "aaaaaaaaaaa", "url": "https://www.youtube.com/watch?v=aaaaaaaaaaa",
                         "title": null, "author": null, "thumb": null}]}]}"""
        val list = dev.johboh.workouttracker.data.net.ApiClient.responseJson
            .decodeFromString(dev.johboh.workouttracker.data.net.ExercisesDto.serializer(), json).exercises
        repo.replaceLibrary(list)

        val yt = repo.details(repo.get("Weighted Hollow Tuck")!!).youtube
        assertEquals(listOf("7_NIi67Q7Ok", "aaaaaaaaaaa"), yt.map { it.id })
        assertEquals("Royale Fitness", yt[0].author)
        assertEquals("/media/youtube/7_NIi67Q7Ok.jpg", yt[0].thumb)
        assertEquals("https://www.youtube.com/watch?v=7_NIi67Q7Ok", yt[0].watchUrl)
        assertEquals(null, yt[1].title)
        // None: an older server, or no links.
        repo.replaceLibrary(listOf(bench))
        assertEquals(emptyList<Any>(), repo.details(repo.get("Bench Press")!!).youtube)
    }

    @Test fun `duplicate names from the server do not break the refresh`() = runTest {
        repo.replaceLibrary(listOf(bench, bench))
        assertEquals(1, repo.count())
    }

    @Test fun `the user's own exercises have text ids, and go when deleted on the web`() = runTest {
        val json = """{"count": 2, "exercises": [
            {"name": "Step-Up", "id": "123", "per_side": true},
            {"name": "Medicine Ball Step-Up", "id": "custom-268671458254", "custom": true, "variant_of": "Step-Up",
             "type": "strength", "fields": ["reps", "bodyweight", "extraWeight"],
             "per_side": true, "per_hand": false, "bar_kg": null,
             "media": [{"source": "provided", "label": "Provided", "kind": "video", "name": "video", "url": "/media/provided/v.mp4?v=1"}]}]}"""
        val list = dev.johboh.workouttracker.data.net.ApiClient.responseJson
            .decodeFromString(dev.johboh.workouttracker.data.net.ExercisesDto.serializer(), json).exercises
        repo.replaceLibrary(list)

        assertEquals("custom-268671458254", repo.get("Medicine Ball Step-Up")!!.exerciseId)
        assertEquals("custom-268671458254", repo.pathSegment("Medicine Ball Step-Up"))
        assertEquals(HowLogged(perSide = true), repo.observeHowLogged().first()["Medicine Ball Step-Up"])

        // Deleted on the web: the server's list is the truth.
        repo.replaceLibrary(list.take(1))
        assertEquals(null, repo.get("Medicine Ball Step-Up"))
    }
}
