package com.hwb.aianswerer.overlay

import android.content.Context
import android.graphics.Color
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.hwb.aianswerer.utils.AppLog

/**
 * Dedicated host for overlay [ComposeView] instances running inside a Service.
 *
 * Encapsulates [LifecycleOwner], [ViewModelStoreOwner], and [SavedStateRegistryOwner]
 * so overlay windows share a single, clean lifecycle independent of any Activity.
 */
class ComposeOverlayHost : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry

    private val _viewModelStore = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = _viewModelStore

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private var isStateRestored = false

    fun onCreate() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        if (!isStateRestored) {
            savedStateRegistryController.performRestore(null)
            isStateRestored = true
        }
        if (!lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.CREATED)) {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }
    }

    fun onStart() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = Lifecycle.State.STARTED
    }

    fun onResume() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun onDestroy() {
        try {
            val current = lifecycleRegistry.currentState
            if (current != Lifecycle.State.DESTROYED) {
                // LifecycleRegistry disallows jumping directly from INITIALIZED to DESTROYED
                if (current == Lifecycle.State.INITIALIZED) {
                    lifecycleRegistry.currentState = Lifecycle.State.CREATED
                }
                lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
            }
        } finally {
            _viewModelStore.clear()
        }
    }

    fun createComposeView(
        context: Context,
        isStealth: Boolean,
        content: @Composable () -> Unit
    ): ComposeView {
        return ComposeView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            clipChildren = false
            setViewTreeLifecycleOwner(this@ComposeOverlayHost)
            setViewTreeViewModelStoreOwner(this@ComposeOverlayHost)
            setViewTreeSavedStateRegistryOwner(this@ComposeOverlayHost)
            setViewCompositionStrategy(
                ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool
            )
            if (isStealth) {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            setContent(content)
        }
    }

    fun disposeView(view: ComposeView?) {
        if (view == null) return
        try {
            view.disposeComposition()
        } catch (e: Exception) {
            AppLog.e("ComposeOverlayHost", "disposeView failed", e)
        }
    }
}
