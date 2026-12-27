package dev.johboh.workouttracker.ui.muscles

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.johboh.workouttracker.data.library.LibraryFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BodyShapesTest {
    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test fun `an arc's flags need no space after them`() {
        assertEquals("M1 2a.23 .23 0 0 1 -.19 -.21zl3 -4", BodyShapes.spaced("M1 2a.23.23 0 01-.19-.21zl3-4"))
        assertEquals("a1 2 0 1 0 5 6 1 2 0 0 1 .5 .25", BodyShapes.spaced("a1 2 0 105 6 1,2 0 01.5.25"))
    }

    @Test fun `every shape is read, on its own side of the figure`() = runTest {
        val shapes = BodyShapes.load(context)
        assertEquals(1448f, shapes.width)
        shapes.views.forEach { (name, view) ->
            val side = if (name == BodyShapes.FRONT) 0f..724f else 724f..1448f
            (view.regions.values.flatten() + view.outline).forEach { p ->
                val b = p.getBounds()
                assertTrue("$name $b", b.width > 0 && b.height > 0 && b.left in side && b.right in side && b.top >= 0 && b.bottom <= shapes.height)
            }
        }
    }

    @Test fun `every muscle of the exercises has its place`() = runTest {
        val shapes = BodyShapes.load(context)
        val library = LibraryFile.parse(context.assets.open("exercises.json").use { it.readBytes().decodeToString() })
        assertEquals(null, library.problem())
        assertEquals(emptySet<String>(), library.groups.values.flatten().toSet() - BodyShapes.REGIONS.keys)
        BodyShapes.REGIONS.values.flatten().forEach { (view, region) -> assertTrue("$view $region", region in shapes.views.getValue(view).regions) }
    }

    @Test fun `a primary muscle wins over a secondary one on the same place`() {
        val l = BodyShapes.levels(listOf("Glutes"), listOf("Abductors", "Quads"))
        assertEquals(mapOf(("back" to "gluteal") to true, ("front" to "quadriceps") to false), l)
    }
}
