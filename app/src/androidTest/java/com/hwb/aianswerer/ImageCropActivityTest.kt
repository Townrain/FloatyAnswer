package com.hwb.aianswerer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hwb.aianswerer.utils.ImageCropUtil
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class ImageCropActivityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private lateinit var image: File
    private val results = LinkedBlockingQueue<Intent>()
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            results.add(intent)
        }
    }

    @Before
    fun prepare() {
        val bitmap = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        try {
            image = File(ImageCropUtil.saveBitmapToTempFile(bitmap, context.cacheDir))
        } finally {
            bitmap.recycle()
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(FloatingWindowService.ACTION_CROP_RESULT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    @After
    fun cleanup() {
        context.unregisterReceiver(receiver)
        image.delete()
    }

    private fun openCrop() = ActivityScenario.launch<ImageCropActivity>(
        Intent(context, ImageCropActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, image.absolutePath)
            putExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION, "test-session")
            putExtra(FloatingWindowService.EXTRA_PAGE_TICKET, 7L)
        }
    )

    private fun awaitState(description: String, predicate: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (!predicate()) {
            check(SystemClock.uptimeMillis() < deadline) { "Timed out waiting for $description" }
            SystemClock.sleep(40)
        }
    }

    // Espresso 3.5.1 依赖 Android 16 已移除的 InputManager.getInstance()。
    private fun ActivityScenario<ImageCropActivity>.clickButton(labelId: Int) {
        lateinit var label: String
        onActivity { label = it.getString(labelId) }
        fun findButton(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == label) return node
            for (index in 0 until node.childCount) {
                val child = node.getChild(index) ?: continue
                findButton(child)?.let { return it }
            }
            return null
        }
        awaitState(label) {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@awaitState false
            if (root.packageName != context.packageName) return@awaitState false
            val button = findButton(root) ?: return@awaitState false
            generateSequence(button) { it.parent }
                .firstOrNull { it.isClickable }?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        awaitState("activity exit") { state == Lifecycle.State.DESTROYED }
    }

    @Test
    fun recreationKeepsImageUntilConfirmationHandsItToService() {
        openCrop().use { scenario ->
            scenario.recreate()
            assertTrue(image.isFile)
            scenario.clickButton(R.string.crop_confirm)
        }
        val result = checkNotNull(results.poll(5, TimeUnit.SECONDS))
        assertEquals(image.absolutePath, result.getStringExtra(FloatingWindowService.EXTRA_IMAGE_PATH))
        assertEquals("test-session", result.getStringExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION))
        assertEquals(7L, result.getLongExtra(FloatingWindowService.EXTRA_PAGE_TICKET, 0L))
        assertTrue(image.length() > 0)
    }

    @Test
    fun cancelDeletesImageWithoutSubmitting() {
        openCrop().use { it.clickButton(R.string.crop_cancel) }
        assertFalse(image.exists())
        assertTrue(results.isEmpty())
    }

    @Test
    fun backgroundCropCanResumeWithOriginalImageAndPage() {
        openCrop().use { scenario ->
            scenario.onActivity { assertTrue(it.moveTaskToBack(true)) }
            awaitState("background") { scenario.state == Lifecycle.State.CREATED }
            context.sendBroadcast(Intent(ImageCropActivity.ACTION_RESUME_CROP).apply {
                setPackage(context.packageName)
                putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, image.absolutePath)
            })
            awaitState("resume") { scenario.state == Lifecycle.State.RESUMED }
            scenario.clickButton(R.string.crop_confirm)
        }
        val result = checkNotNull(results.poll(5, TimeUnit.SECONDS))
        assertEquals(image.absolutePath, result.getStringExtra(FloatingWindowService.EXTRA_IMAGE_PATH))
        assertEquals(7L, result.getLongExtra(FloatingWindowService.EXTRA_PAGE_TICKET, 0L))
    }

    @Test
    fun delayedDismissOnlyClosesItsOwnCrop() {
        val replacement = File.createTempFile("temp_crop_", ".jpg", context.cacheDir)
        try {
            image.copyTo(replacement, overwrite = true)
            openCrop().use { scenario ->
                scenario.onActivity { activity ->
                    activity.startActivity(Intent(activity, ImageCropActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, replacement.absolutePath)
                        putExtra(FloatingWindowService.EXTRA_CAPTURE_SESSION, "new-session")
                    })
                }
                awaitState("replacement") { !image.exists() }
                fun dismiss(path: String) {
                    context.sendBroadcast(Intent(ImageCropActivity.ACTION_DISMISS_CROP).apply {
                        setPackage(context.packageName)
                        putExtra(ImageCropActivity.EXTRA_IMAGE_PATH, path)
                    })
                    instrumentation.waitForIdleSync()
                }
                dismiss(image.absolutePath)
                scenario.onActivity {
                    assertFalse(it.isFinishing)
                    assertEquals(replacement.absolutePath, it.intent.getStringExtra(ImageCropActivity.EXTRA_IMAGE_PATH))
                }
                assertTrue(replacement.exists())
                dismiss(replacement.absolutePath)
                awaitState("dismiss") { scenario.state == Lifecycle.State.DESTROYED }
                assertFalse(replacement.exists())
                assertTrue(results.isEmpty())
            }
        } finally {
            replacement.delete()
        }
    }
}
