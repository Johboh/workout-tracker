package dev.johboh.workouttracker

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.johboh.workouttracker.data.net.ExerciseDto
import dev.johboh.workouttracker.domain.model.Field
import dev.johboh.workouttracker.domain.model.SetValues
import dev.johboh.workouttracker.domain.session.SessionOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The number pad's bottom-left key says what it types: "." for a weight, ":" for a time (and it
 * types one), nothing for reps. Offline throughout, with a library made here.
 */
@RunWith(AndroidJUnit4::class)
class PadSeparatorTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val i = InstrumentationRegistry.getInstrumentation()
    private val c get() = i.targetContext.container

    @Before fun isolate() = runBlocking {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            i.uiAutomation.grantRuntimePermission(i.targetContext.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        c.settings.setServerUrl(TemplateEditorTest.OFFLINE_URL)
        c.syncEngine.run()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.exercises.replaceLibrary(
            listOf(
                ExerciseDto("Lat Pulldown", "strength", fields = listOf("weight", "reps")),
                ExerciseDto("Rowing", "cardio", fields = listOf("distanceM", "time")),
            ),
        )
    }

    @After fun restore() = runBlocking {
        c.sessions.discard()
        withContext(Dispatchers.IO) { c.database.clearAllTables() }
        c.settings.setServerUrl(TestServer.url)
        Unit
    }

    @Test fun theKeySaysDotForWeightColonForTimeAndTypesThem() = runBlocking {
        c.starter.empty("TEST Pad keys")
        val lookup = c.exercises.lookup()
        c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref("Lat Pulldown"), listOf(SetValues(weight = 50.0, reps = 8))) }
        c.sessions.update { SessionOps.addExerciseBlock(it, lookup.ref("Rowing"), listOf(SetValues(distanceM = 500.0, timeSec = 120))) }
        val s = c.sessions.current()!!
        val pull = s.blocks[0].exercises[0].sets[0]
        val row = s.blocks[1].exercises[0].sets[0]
        fun cell(id: Long, f: Field) = rule.onNodeWithTag("cell_${id}_${f.column}")
        fun key(tag: String) = rule.onNodeWithTag(tag).performClick()
        fun current() = runBlocking { c.sessions.current()!! }.sets.toList()

        rule.waitUntil(20_000) { rule.onAllNodes(hasTestTag("cell_${pull.id}_${Field.Weight.column}")).fetchSemanticsNodes().isNotEmpty() }

        // Weight: ".", and 62.5 typed with it.
        cell(pull.id, Field.Weight).performClick()
        rule.onNodeWithTag("pad_dot").assertTextEquals(".").assertIsEnabled()
        listOf("pad_6", "pad_2", "pad_dot", "pad_5").forEach(::key)
        rule.onNodeWithTag("pad_value").assertTextContains("62.5", substring = true)
        // Reps: no separator.
        key("pad_next")
        rule.onNodeWithTag("pad_dot").assertIsNotEnabled()
        key("pad_done")
        rule.waitUntil(5_000) { current().first { it.id == pull.id }.values.weight == 62.5 }

        // Time: ":", and 4:30 typed with it.
        cell(row.id, Field.Time).performClick()
        rule.onNodeWithTag("pad_dot").assertTextEquals(":").assertIsEnabled()
        listOf("pad_4", "pad_dot", "pad_3", "pad_0").forEach(::key)
        rule.onNodeWithTag("pad_value").assertTextContains("4:30", substring = true)
        key("pad_done")
        rule.waitUntil(5_000) { current().first { it.id == row.id }.values.timeSec == 270 }
        assertEquals(500.0, current().first { it.id == row.id }.values.distanceM)
        Unit
    }
}
