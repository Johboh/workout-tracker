package dev.johboh.workouttracker.data.sync

import dev.johboh.workouttracker.data.net.ApiClient
import dev.johboh.workouttracker.data.net.ApiResult
import dev.johboh.workouttracker.data.repo.TemplateRepo
import dev.johboh.workouttracker.LiveServer
import dev.johboh.workouttracker.domain.model.BlockType
import dev.johboh.workouttracker.domain.model.TBlock
import dev.johboh.workouttracker.domain.model.TExercise
import dev.johboh.workouttracker.domain.model.TSet
import dev.johboh.workouttracker.domain.model.Template
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * The template API on the live server, end to end. It only touches one template it creates itself,
 * named "TEST …", and deletes it at the end whatever happens. Opt-in: -Plive=true.
 */
class LiveTemplateTest {
    private val api = ApiClient({ LiveServer.url })

    @Before fun optIn() = assumeTrue("live tests are opt-in: -Plive=true", System.getProperty("live") == "true")

    private val template = Template(
        name = "TEST Live template",
        note = "Created by the app's test suite; deleted again at once.",
        blocks = listOf(
            TBlock(BlockType.Exercise, exercises = listOf(TExercise("Bench Press", sets = listOf(TSet(weight = 60.0, reps = 5, warmup = true), TSet(weight = 80.0, reps = 5, max = true, comment = "TEST"))))),
            TBlock(BlockType.Emom, rounds = 2, intervalSeconds = 60, exercises = listOf(TExercise("Plank", sets = listOf(TSet(time = "00:00:45"), TSet(time = "00:00:45"))))),
        ),
    )

    @Test fun putReadUpdateConflictDelete() = runBlocking {
        val id = TemplateRepo.newId()
        try {
            val created = api.call { putTemplate(id, ApiClient.templateBody(template, null)) } as ApiResult.Ok
            val rev1 = created.value.rev

            val read = api.call { template(id) } as ApiResult.Ok
            assertEquals(template, read.value.template())

            val changed = template.copy(note = "TEST changed")
            val updated = api.call { putTemplate(id, ApiClient.templateBody(changed, rev1)) } as ApiResult.Ok
            assertTrue(updated.value.rev > rev1)

            val stale = api.call { putTemplate(id, ApiClient.templateBody(template, rev1)) } as ApiResult.HttpError
            assertEquals(409, stale.code)

            val deleted = api.call { deleteTemplate(id) } as ApiResult.Ok
            assertTrue(deleted.value.deleted)
            val since = api.call { templates(updated.value.rev) } as ApiResult.Ok
            val tomb = since.value.templates.single { it.id == id }
            assertTrue(tomb.deleted)
            assertEquals(null, tomb.template())
        } finally {
            api.call { deleteTemplate(id) }
        }
    }
}
