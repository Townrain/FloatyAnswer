package com.hwb.aianswerer.ui.navigation

import androidx.compose.runtime.withFrameNanos

internal suspend fun awaitFrame() {
    withFrameNanos { }
}
