package com.floaty.gemini

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Copies a user-picked Gemma `.task` file into app-private storage so MediaPipe can open it by path.
 *
 * The copy is owned by an application-lifetime scope, not an Activity, so rotating the screen or
 * leaving the app does not cancel it. UI observes [state]; toasts are always posted on the main
 * thread. Only one import runs at a time.
 */
object ModelImporter {

    data class State(
        val running: Boolean = false,
        val label: String = ""
    )

    private const val TAG = "ModelImporter"
    private const val MODEL_EXTENSION = ".task"

    /** Headroom kept free beyond the picked file size for the rename and general system use. */
    private const val FREE_SPACE_MARGIN_BYTES = 50L * 1024 * 1024

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val _state = MutableStateFlow(State())
    private val completionPending = AtomicBoolean(false)

    /** Current import progress; collect it on the main thread to update views. */
    val state: StateFlow<State> = _state.asStateFlow()

    /** Starts copying [uri] into [OfflineEngine.modelTarget]. Returns false (with a toast) when invalid. */
    fun import(context: Context, uri: Uri): Boolean {
        val app = context.applicationContext
        val current = _state.value
        if (current.running) {
            toast(app, "A model import is already running")
            return false
        }

        val name = queryDisplayName(app, uri) ?: "model.task"
        if (!name.endsWith(MODEL_EXTENSION, ignoreCase = true)) {
            toast(app, "Please choose a .task model file (for example gemma3-1b-it-int4.task).")
            return false
        }
        if (!_state.compareAndSet(current, State(running = true, label = "Importing…"))) {
            toast(app, "A model import is already running")
            return false
        }

        appScope.launch {
            val part = File(
                OfflineEngine.modelTarget(app).parentFile,
                "offline-llm.task.part." + UUID.randomUUID()
            )
            var success = false
            try {
                copyModel(app, uri, name, part)
                success = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Model import failed", e)
                toast(app, "Import failed: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                if (!success) part.delete()
                // Set before publishing the state so a collector that sees running = false can
                // consume the flag without a race. The UI then tells the service to drop its
                // native engine (the model file may have been replaced or removed).
                completionPending.set(true)
                _state.value = State(running = false, label = "")
            }
        }
        return true
    }

    /**
     * True once per finished import (success or failure), until consumed by the UI. Survives
     * Activity recreation and an import finishing while no Activity is collecting the state.
     */
    fun consumeCompletionPending(): Boolean = completionPending.getAndSet(false)

    /**
     * Deletes leftover `.part` files from an earlier process death or crash. Never called while an
     * import is running: a live copy uses a unique temporary name and is not touched.
     */
    fun cleanupStalePart(context: Context) {
        if (_state.value.running) return
        val dir = OfflineEngine.modelTarget(context.applicationContext).parentFile ?: return
        val stale = dir.listFiles { f -> f.isFile && f.name.startsWith("offline-llm.task.part") } ?: return
        for (file in stale) {
            if (file.delete()) Log.i(TAG, "Deleted stale partial model ${file.name}")
        }
    }

    private suspend fun copyModel(app: Context, uri: Uri, name: String, part: File) {
        val target = OfflineEngine.modelTarget(app)
        val dir = target.parentFile ?: throw IOException("Model folder is unavailable")
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Could not create the model folder")
        val total = querySize(app, uri)
        val needed = total.coerceAtLeast(0L) + FREE_SPACE_MARGIN_BYTES
        val allocatable = allocatableBytes(app, dir)
        if (allocatable >= 0L && allocatable < needed) {
            throw IOException("Not enough free space (needs ${needed / (1024 * 1024)} MB)")
        }
        app.contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IOException("Could not open the file")
            part.outputStream().use { out ->
                val buffer = ByteArray(1024 * 1024)
                var copied = 0L
                var lastLabel = ""
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    copied += n
                    val label = if (total > 0) {
                        "Importing… ${((copied * 100) / total).coerceAtMost(100)}%"
                    } else {
                        "Importing… ${copied / (1024 * 1024)} MB"
                    }
                    if (label != lastLabel) {
                        lastLabel = label
                        _state.update { it.copy(label = label) }
                    }
                }
                out.flush()
            }
        }
        if (!part.isFile || part.length() == 0L) throw IOException("The selected file is empty")
        // Atomic same-directory rename keeps the old model intact if replacement fails;
        // fall back to delete + rename only on filesystems where renameTo does not overwrite.
        if (!part.renameTo(target)) {
            if (target.exists() && !target.delete()) throw IOException("Could not replace the old model file")
            if (!part.renameTo(target)) throw IOException("Could not save the model file")
        }
        SettingsStore(app).offlineModelName = name
        toast(app, "Gemma model imported. Offline translations will now sound natural.")
    }

    @SuppressLint("UsableSpace") // only used if getAllocatableBytes throws
    private fun allocatableBytes(context: Context, dir: File): Long {
        try {
            val sm = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager ?: return dir.usableSpace
            val uuid = sm.getUuidForPath(dir)
            return sm.getAllocatableBytes(uuid)
        } catch (e: Exception) {
            Log.w(TAG, "getAllocatableBytes failed; using usableSpace", e)
        }
        return dir.usableSpace
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun querySize(context: Context, uri: Uri): Long =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
        } ?: -1L

    private fun toast(context: Context, message: String) {
        mainHandler.post { Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show() }
    }
}
