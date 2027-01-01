package com.hwb.aianswerer.overlay

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowManager
import com.hwb.aianswerer.FloatingWindowManager.WindowId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Requires an unlocked device and an existing overlay grant. No screenshots are saved. */
@RunWith(AndroidJUnit4::class)
class OverlayCaptureProtectionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun overlayIsProtectedAcrossCaptureAndRestore() = verifyCaptureProtection(fallback = false)

    @Test
    fun secureFlagProtectsOverlayWhenSurfaceOmissionIsUnavailable() = verifyCaptureProtection(fallback = true)

    private fun verifyCaptureProtection(fallback: Boolean) {
        val context = instrumentation.targetContext
        assumeTrue("Overlay permission required", Settings.canDrawOverlays(context))
        val windows = if (fallback) {
            FloatingWindowManager(context, skipScreenshotApplier = { _, _ -> })
        } else {
            FloatingWindowManager(context)
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            try {
                scenario.onActivity { activity ->
                    activity.setContentView(View(activity).apply { setBackgroundColor(Color.BLUE) })
                    val marker = View(activity).apply { setBackgroundColor(Color.RED) }
                    val params = windows.createLayoutParams(WindowId.A, 120, isStealth = false)
                    params.gravity = Gravity.CENTER
                    windows.attachA(marker, params)
                }
                awaitFrame("visible") { it.isRed() }
                scenario.onActivity { windows.setAllStealthProtection(true) }
                awaitFrame("protected") { it.isProtected() }

                scenario.onActivity {
                    windows.setCaptureAlpha(0f)
                    windows.setAllStealthProtection(false)
                    // A concurrent UI refresh must not undo the temporary alpha.
                    windows.setAllAlpha(Constants.VISIBLE_ALPHA)
                    assertEquals(0f, windows.aParams!!.alpha, 0f)
                }
                awaitFrame("app capture") { it.isBlue() }
                scenario.onActivity {
                    windows.setAllStealthProtection(true)
                    windows.setCaptureAlpha(Constants.STEALTH_ALPHA)
                    assertEquals(Constants.STEALTH_ALPHA, windows.aParams!!.alpha, 0f)
                    assertTrue(windows.aParams!!.flags and FLAG_SECURE != 0)
                    assertTrue(windows.aView!!.isAttachedToWindow)
                }
                awaitFrame("restored") { it.isProtected() }
                scenario.onActivity { windows.setAllStealthProtection(false) }
                awaitFrame("visible again") { it.isRed() }
            } finally {
                instrumentation.runOnMainSync { windows.detachA() }
            }
        }
    }

    // The blue reference beside the marker rules out a blank or stale activity frame.
    private fun awaitFrame(stage: String, matches: (Int) -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 5_000L
        do {
            instrumentation.waitForIdleSync()
            SystemClock.sleep(80)
            val screenshot = instrumentation.uiAutomation.takeScreenshot() ?: continue
            val image = if (screenshot.config == Bitmap.Config.HARDWARE) {
                screenshot.copy(Bitmap.Config.ARGB_8888, false)
            } else screenshot
            try {
                val middle = image.getPixel(image.width / 2, image.height / 2)
                val reference = image.getPixel(image.width / 4, image.height / 2)
                if (reference.isBlue() && matches(middle)) {
                    Log.i("OverlayCaptureTest", "$stage: " + when {
                        middle.isRed() -> "marker"
                        middle.isBlue() -> "background"
                        else -> "masked"
                    })
                    return
                }
            } finally {
                if (image !== screenshot) image.recycle()
                screenshot.recycle()
            }
        } while (SystemClock.elapsedRealtime() < deadline)
        throw AssertionError("Expected overlay frame not observed at $stage")
    }

    private fun Int.isRed() = Color.red(this) > 190 && Color.green(this) < 65 && Color.blue(this) < 65
    private fun Int.isBlue() = Color.blue(this) > 190 && Color.green(this) < 65 && Color.red(this) < 65
    private fun Int.isProtected() = isBlue() || (Color.red(this) < 65 && Color.green(this) < 65 && Color.blue(this) < 65)
}
