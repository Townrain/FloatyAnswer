package com.hwb.aianswerer.capture.shizuku

import android.content.pm.PackageManager
import android.content.pm.PackageInfo
import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import rikka.shizuku.Shizuku

/**
 * Pure JVM tests for P2-11 ShizukuManager permission/bookkeeping invariants.
 * Uses an injectable [ShizukuFacade] so no real Shizuku binder or device is required.
 */
class ShizukuManagerTest {

    private class FakeFacade : ShizukuFacade {
        var ping = true
        var preV11 = false
        var granted = PackageManager.PERMISSION_DENIED
        var rationale = false
        var requestThrows: Throwable? = null
        var requestCalls = 0
        val permissionListeners = mutableListOf<Shizuku.OnRequestPermissionResultListener>()
        val deadListeners = mutableListOf<Shizuku.OnBinderDeadListener>()
        val receivedListeners = mutableListOf<Shizuku.OnBinderReceivedListener>()

        override fun pingBinder() = ping
        override fun isPreV11() = preV11
        override fun checkSelfPermission() = granted
        override fun shouldShowRequestPermissionRationale() = rationale
        override fun requestPermission(requestCode: Int) {
            requestCalls++
            requestThrows?.let { throw it }
        }
        override fun addBinderReceivedListenerSticky(listener: Shizuku.OnBinderReceivedListener) {
            receivedListeners.add(listener)
        }
        override fun addBinderDeadListener(listener: Shizuku.OnBinderDeadListener) {
            deadListeners.add(listener)
        }
        override fun addRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener) {
            permissionListeners.add(listener)
        }
        override fun removeRequestPermissionResultListener(listener: Shizuku.OnRequestPermissionResultListener) {
            permissionListeners.remove(listener)
        }
        override fun removeBinderDeadListener(listener: Shizuku.OnBinderDeadListener) {
            deadListeners.remove(listener)
        }
    }

    private lateinit var facade: FakeFacade
    private lateinit var context: Context

    @Before
    fun setUp() {
        facade = FakeFacade()
        context = mockk(relaxed = true)
        every { context.applicationContext } returns context
        every { context.packageName } returns "com.hwb.aianswerer"
        val pkgInfo = mockk<PackageInfo>(relaxed = true)
        val pm = mockk<PackageManager>(relaxed = true)
        every { context.packageManager } returns pm
        every { pm.getPackageInfo(ShizukuManager.SHIZUKU_PACKAGE, 0) } returns pkgInfo
        ShizukuManager.resetForTest(facade)
    }

    @After
    fun tearDown() {
        ShizukuManager.resetForTest()
    }

    @Test
    fun `requestPermission throwing after add removes pending and invokes callback exactly once`() {
        facade.requestThrows = IllegalStateException("request failed")
        val results = mutableListOf<Boolean>()

        val requested = ShizukuManager.requestPermission(context) { results.add(it) }

        assertFalse(requested)
        assertEquals(listOf(false), results)
        assertEquals(1, facade.requestCalls)
        // 旧 pending 已清理：后续授权结果不得再触发已经失败的回调
        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)
        assertEquals(listOf(false), results)
    }

    @Test
    fun `requestPermission delivers once even when result listener fires twice`() {
        val results = mutableListOf<Boolean>()
        assertTrue(ShizukuManager.requestPermission(context) { results.add(it) })

        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)
        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)

        assertEquals(listOf(true), results)
    }

    @Test
    fun `requestPermission ignores unrelated request codes`() {
        val results = mutableListOf<Boolean>()
        assertTrue(ShizukuManager.requestPermission(context) { results.add(it) })

        ShizukuManager.onPermissionResultForTest(9999, PackageManager.PERMISSION_GRANTED)
        assertEquals(emptyList<Boolean>(), results)

        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_DENIED)
        assertEquals(listOf(false), results)
    }

    @Test
    fun `binder dead clears pending and notifies false so old callback cannot fire later`() {
        val results = mutableListOf<Boolean>()
        assertTrue(ShizukuManager.requestPermission(context) { results.add(it) })

        ShizukuManager.onBinderDeadForTest()
        assertEquals(listOf(false), results)

        // 旧会话的授权结果不应再触发旧回调
        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)
        assertEquals(listOf(false), results)
    }

    @Test
    fun `second request cancels old pending handler and only new callback receives new result`() {
        val first = mutableListOf<Boolean>()
        val second = mutableListOf<Boolean>()

        assertTrue(ShizukuManager.requestPermission(context) { first.add(it) })
        assertTrue(ShizukuManager.requestPermission(context) { second.add(it) })

        // 旧请求被新请求取代：旧回调以 false 结束，不能被后续授权误触发为 true
        assertEquals(listOf(false), first)
        assertTrue(second.isEmpty())

        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)
        assertEquals(listOf(false), first)
        assertEquals(listOf(true), second)
    }

    @Test
    fun `failed request then successful request does not let stale callback fire on later grant`() {
        val first = mutableListOf<Boolean>()
        val second = mutableListOf<Boolean>()

        facade.requestThrows = IllegalStateException("first failed")
        assertFalse(ShizukuManager.requestPermission(context) { first.add(it) })
        assertEquals(listOf(false), first)

        facade.requestThrows = null
        assertTrue(ShizukuManager.requestPermission(context) { second.add(it) })
        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)

        assertEquals(listOf(false), first)
        assertEquals(listOf(true), second)
    }

    @Test
    fun `ready status callbacks true synchronously without registering pending`() {
        facade.granted = PackageManager.PERMISSION_GRANTED
        val results = mutableListOf<Boolean>()

        assertTrue(ShizukuManager.requestPermission(context) { results.add(it) })
        assertEquals(listOf(true), results)
        assertEquals(0, facade.requestCalls)

        // 无 pending 时收到授权结果不应有额外副作用
        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_DENIED)
        assertEquals(listOf(true), results)
    }

    @Test
    fun `permanent rationale denial callbacks false and does not register pending`() {
        facade.rationale = true
        val results = mutableListOf<Boolean>()

        assertFalse(ShizukuManager.requestPermission(context) { results.add(it) })
        assertEquals(listOf(false), results)
        assertEquals(0, facade.requestCalls)

        ShizukuManager.onPermissionResultForTest(10086, PackageManager.PERMISSION_GRANTED)
        assertEquals(listOf(false), results)
    }
}
