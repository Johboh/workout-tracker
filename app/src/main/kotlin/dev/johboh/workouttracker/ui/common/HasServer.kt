package dev.johboh.workouttracker.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.johboh.workouttracker.container

/** Whether the app has a server: without one, what needs it is not shown. */
@Composable
fun hasServer(): Boolean {
    val has by LocalContext.current.container.hasServer.collectAsStateWithLifecycle()
    return has == true
}
