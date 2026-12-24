package dev.johboh.workouttracker.ui.settings

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import dev.johboh.workouttracker.domain.LocalNetwork
import dev.johboh.workouttracker.domain.ServerUrl
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * From Android 17 on an app may reach devices on the user's own network only with a permission; without it
 * the server just seems to be away.
 */
object LocalNetworkAccess {
    const val PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

    fun missing(context: Context): Boolean = Build.VERSION.SDK_INT >= 37 &&
        ContextCompat.checkSelfPermission(context, PERMISSION) != PackageManager.PERMISSION_GRANTED

    /** Is the server at [url] on the local network? False when that cannot be told. */
    suspend fun isLocal(url: String): Boolean {
        val valid = ServerUrl.parse(url) as? ServerUrl.Result.Valid ?: return false
        val host = URI(valid.url).host ?: return false
        if (LocalNetwork.isLocalName(host)) return true
        // In a scope of its own: a lookup cannot be cancelled, and a name server that does not answer must
        // not hold up the button.
        val lookup = CoroutineScope(Dispatchers.IO).async {
            try {
                InetAddress.getAllByName(host.removeSurrounding("[", "]")).any(LocalNetwork::isLocal)
            } catch (e: IOException) {
                false
            }
        }
        return withTimeoutOrNull(2_000) { lookup.await() } ?: false
    }
}

/** Runs an action that contacts the server at a url, after asking for the permission if that server needs it. */
@Composable
fun rememberWithLocalNetwork(): (url: String, action: () -> Unit) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var next by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Whatever the answer: the server may be reachable in another way, and else the page says that it is not.
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        next?.invoke()
        next = null
    }
    return { url, action ->
        if (!LocalNetworkAccess.missing(context)) {
            action()
        } else {
            scope.launch {
                if (LocalNetworkAccess.isLocal(url)) {
                    next = action
                    ask.launch(LocalNetworkAccess.PERMISSION)
                } else {
                    action()
                }
            }
        }
    }
}
