package dev.johboh.workouttracker.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LaunchTest {
    private val app = AppDriver()

    @Test fun launchesAfterForceStop() {
        app.launch()
        app.waitForText("Workouts")
        app.forceStop()
        app.launch()
        app.waitForText("Workouts")
        app.waitForText("History")
    }
}
