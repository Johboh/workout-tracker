package dev.johboh.workouttracker

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.ComposeTestRule
import java.io.File
import org.robolectric.shadows.ShadowDialog

/** Like [UiTestSetup.shot], of the dialog on top: it is a window of its own, so not in the activity's picture. */
fun shotDialog(rule: ComposeTestRule, name: String) {
    val dir = System.getProperty("shots") ?: return
    rule.waitForIdle()
    rule.runOnUiThread {
        val v = checkNotNull(ShadowDialog.getLatestDialog()?.window?.decorView) { "no dialog" }
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
