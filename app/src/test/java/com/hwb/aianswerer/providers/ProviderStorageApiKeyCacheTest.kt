package com.hwb.aianswerer.providers

import android.content.SharedPreferences
import com.hwb.aianswerer.config.ConfigRevision
import com.tencent.mmkv.MMKV
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * ProviderStorage API Key 内存缓存回归测试。
 *
 * 纯 JVM 测试：通过反射注入 Fake SharedPreferences 与 relaxed MMKV mock，
 * 不依赖 EncryptedSharedPreferences/Tink 或 Android 运行时。
 */
class ProviderStorageApiKeyCacheTest {

    private lateinit var prefs: FakeSharedPreferences
    private lateinit var mmkvMock: MMKV
    private var previousPrefs: SharedPreferences? = null
    private var previousMmkv: MMKV? = null

    private val securePrefsField =
        ProviderStorage::class.java.getDeclaredField("securePrefs").apply { isAccessible = true }
    private val mmkvField =
        ProviderStorage::class.java.getDeclaredField("mmkv").apply { isAccessible = true }

    @Before
    fun setUp() {
        previousPrefs = securePrefsField.get(ProviderStorage) as SharedPreferences?
        previousMmkv = mmkvField.get(ProviderStorage) as MMKV?
        ProviderStorage.invalidateCaches()
        prefs = FakeSharedPreferences()
        mmkvMock = mockk(relaxed = true)
        securePrefsField.set(ProviderStorage, prefs)
        mmkvField.set(ProviderStorage, mmkvMock)
    }

    @After
    fun tearDown() {
        ProviderStorage.invalidateCaches()
        securePrefsField.set(ProviderStorage, previousPrefs)
        mmkvField.set(ProviderStorage, previousMmkv)
    }

    @Test
    fun `命中缓存后不再重复读取存储`() {
        prefs.seed(keyOf("cached"), "sk-cached")

        assertEquals("sk-cached", ProviderStorage.getUserApiKey("cached"))
        assertEquals("sk-cached", ProviderStorage.getUserApiKey("cached"))
        assertEquals(1, prefs.getStringCalls.get())
    }

    @Test
    fun `保存后立即可读且不回读底层存储`() {
        ProviderStorage.saveUserApiKey("saved", "sk-new")

        assertEquals("sk-new", ProviderStorage.getUserApiKey("saved"))
        assertEquals("sk-new", prefs.peek(keyOf("saved")))
        assertEquals(0, prefs.getStringCalls.get())
    }

    @Test
    fun `保存空串覆盖旧 Key 后不会回落到旧值`() {
        ProviderStorage.saveUserApiKey("cleared", "sk-old")
        assertEquals("sk-old", ProviderStorage.getUserApiKey("cleared"))

        ProviderStorage.saveUserApiKey("cleared", "")

        assertEquals("", ProviderStorage.getUserApiKey("cleared"))
        assertEquals("", prefs.peek(keyOf("cleared")))
    }

    @Test
    fun `删除后缓存与底层 Key 一并清除且不影响其他厂商`() {
        ProviderStorage.saveUserApiKey("gone", "sk-gone")
        ProviderStorage.saveUserApiKey("keep", "sk-keep")
        assertEquals("sk-gone", ProviderStorage.getUserApiKey("gone"))

        ProviderStorage.deleteUserConfig("gone")

        assertFalse(prefs.contains(keyOf("gone")))
        assertEquals("", ProviderStorage.getUserApiKey("gone"))
        assertEquals("sk-keep", ProviderStorage.getUserApiKey("keep"))
    }

    @Test
    fun `clearAll 同时清空缓存与底层存储并递增 ConfigRevision`() {
        ProviderStorage.saveUserApiKey("p", "sk-old")
        assertEquals("sk-old", ProviderStorage.getUserApiKey("p"))
        val revBefore = ConfigRevision.current

        ProviderStorage.clearAll()

        assertFalse(prefs.contains(keyOf("p")))
        assertEquals("", ProviderStorage.getUserApiKey("p"))
        assertTrue(
            "clearAll() 应递增 ConfigRevision.current (before=$revBefore, after=${ConfigRevision.current})",
            ConfigRevision.current > revBefore
        )
    }

    @Test
    fun `加密存储未初始化时返回空且不缓存临时空值`() {
        securePrefsField.set(ProviderStorage, null)
        prefs.seed(keyOf("p"), "sk-real")

        assertEquals("", ProviderStorage.getUserApiKey("p"))
        assertEquals(0, prefs.getStringCalls.get())

        securePrefsField.set(ProviderStorage, prefs)
        assertEquals("sk-real", ProviderStorage.getUserApiKey("p"))
        assertEquals(1, prefs.getStringCalls.get())
    }

    @Test
    fun `读取抛异常时返回空且不缓存临时空值`() {
        prefs.seed(keyOf("p"), "sk-real")
        prefs.readFailure = IllegalStateException("decrypt failed")

        assertEquals("", ProviderStorage.getUserApiKey("p"))

        prefs.readFailure = null
        assertEquals("sk-real", ProviderStorage.getUserApiKey("p"))
        assertEquals(2, prefs.getStringCalls.get())
    }

    @Test
    fun `edit 返回 null 时不写入脏缓存`() {
        prefs.seed(keyOf("p"), "sk-persisted")
        prefs.returnNullEditor = true

        ProviderStorage.saveUserApiKey("p", "sk-new")

        assertEquals("sk-persisted", ProviderStorage.getUserApiKey("p"))
        assertEquals("sk-persisted", prefs.peek(keyOf("p")))
    }

    @Test
    fun `保存抛异常时移除旧缓存并保留底层可读值`() {
        ProviderStorage.saveUserApiKey("p", "sk-old")
        assertEquals("sk-old", ProviderStorage.getUserApiKey("p"))
        assertEquals(0, prefs.getStringCalls.get())

        prefs.editFailure = IllegalStateException("write failed")
        ProviderStorage.saveUserApiKey("p", "sk-new")

        assertEquals("sk-old", ProviderStorage.getUserApiKey("p"))
        assertEquals(1, prefs.getStringCalls.get())
    }

    @Test
    fun `并发保存不会让旧 Key 回填缓存`() {
        assertMutationWinsOverInFlightRead("sk-new") {
            ProviderStorage.saveUserApiKey("race", "sk-new")
        }
    }

    @Test
    fun `并发删除不会让旧 Key 残留缓存`() {
        assertMutationWinsOverInFlightRead("") {
            ProviderStorage.deleteUserConfig("race")
        }
    }

    @Test
    fun `并发清空不会让旧 Key 回填缓存`() {
        assertMutationWinsOverInFlightRead("") {
            ProviderStorage.clearAll()
        }
    }

    /**
     * 让读线程停在 getString 返回旧值之前，再启动写/删/清操作。
     * 旧实现会在读线程阻塞期间完成变更，随后被读线程回填旧缓存；修复后变更必须等读锁释放。
     */
    private fun assertMutationWinsOverInFlightRead(expected: String, mutation: () -> Unit) {
        val providerId = "race"
        val prefKey = keyOf(providerId)
        prefs.seed(prefKey, "sk-old")

        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val blockFirstRead = AtomicBoolean(true)
        prefs.onGetString = {
            if (blockFirstRead.compareAndSet(true, false)) {
                readStarted.countDown()
                releaseRead.await(5, TimeUnit.SECONDS)
            }
        }

        val firstRead = AtomicReference<String>()
        val reader = startWorker { firstRead.set(ProviderStorage.getUserApiKey(providerId)) }
        var mutator: Worker? = null
        try {
            assertTrue("读线程未进入底层读取", readStarted.await(5, TimeUnit.SECONDS))
            val mutationDone = CountDownLatch(1)
            mutator = startWorker {
                mutation()
                mutationDone.countDown()
            }
            // 只用于给旧实现留出完成变更的窗口；修复实现会被 apiKeyLock 阻塞，等超时后释放读线程。
            mutationDone.await(250, TimeUnit.MILLISECONDS)
        } finally {
            releaseRead.countDown()
            reader.thread.join(5_000)
            mutator?.thread?.join(5_000)
        }

        joinWorker(reader)
        joinWorker(mutator!!)
        assertEquals("sk-old", firstRead.get())
        assertEquals(expected, ProviderStorage.getUserApiKey(providerId))
        if (expected.isEmpty()) {
            assertFalse(prefs.contains(prefKey))
        } else {
            assertEquals(expected, prefs.peek(prefKey))
        }
    }

    private fun keyOf(providerId: String) = "provider_key_$providerId"

    private fun startWorker(block: () -> Unit): Worker {
        val worker = Worker(block)
        worker.thread.start()
        return worker
    }

    private fun joinWorker(worker: Worker) {
        worker.thread.join(5_000)
        assertFalse("worker 线程未在超时内结束", worker.thread.isAlive)
        assertNull("worker 线程抛出异常: ${worker.error.get()}", worker.error.get())
    }

    private class Worker(block: () -> Unit) {
        val error = AtomicReference<Throwable?>()
        val thread = Thread({
            try {
                block()
            } catch (t: Throwable) {
                error.set(t)
            }
        }, "provider-storage-test").apply { isDaemon = true }
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val values = ConcurrentHashMap<String, String>()
        val getStringCalls = AtomicInteger(0)

        @Volatile var returnNullEditor = false
        @Volatile var readFailure: RuntimeException? = null
        @Volatile var editFailure: RuntimeException? = null
        @Volatile var onGetString: ((String?) -> Unit)? = null

        fun seed(key: String, value: String) { values[key] = value }
        fun peek(key: String): String? = values[key]

        override fun getAll(): MutableMap<String, *> = HashMap(values)

        override fun getString(key: String?, defValue: String?): String? {
            getStringCalls.incrementAndGet()
            readFailure?.let { throw it }
            val value = key?.let { values[it] }
            onGetString?.invoke(key)
            return value ?: defValue
        }

        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = defValue
        override fun getLong(key: String?, defValue: Long): Long = defValue
        override fun getFloat(key: String?, defValue: Float): Float = defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = defValue
        override fun contains(key: String?): Boolean = key != null && values.containsKey(key)

        override fun edit(): SharedPreferences.Editor? {
            editFailure?.let { throw it }
            return if (returnNullEditor) null else FakeEditor()
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) {}

        private inner class FakeEditor : SharedPreferences.Editor {
            private val updates = LinkedHashMap<String, String?>()
            private val removals = HashSet<String>()
            private var clearRequested = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                if (key != null) {
                    removals.remove(key)
                    updates[key] = value
                }
                return this
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = this
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = this
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = this
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = this
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = this

            override fun remove(key: String?): SharedPreferences.Editor {
                if (key != null) {
                    updates.remove(key)
                    removals.add(key)
                }
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearRequested = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) values.clear()
                removals.forEach { values.remove(it) }
                updates.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }
    }
}
