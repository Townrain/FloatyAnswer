package com.hwb.aianswerer.overlay

import android.content.Context
import android.widget.Toast
import com.hwb.aianswerer.FloatingWindowViewModel
import com.hwb.aianswerer.ImageCollector
import com.hwb.aianswerer.R
import com.hwb.aianswerer.RecordingCoordinator
import com.hwb.aianswerer.SettingsService
import com.hwb.aianswerer.api.search.WebSearchSelection
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.providers.WebSearchStorage
import com.hwb.aianswerer.ui.components.IcBulb
import com.hwb.aianswerer.ui.components.IcAudioQuestion
import com.hwb.aianswerer.ui.components.IcDirectShot
import com.hwb.aianswerer.ui.components.IcGlobe
import com.hwb.aianswerer.ui.components.IcImage
import com.hwb.aianswerer.ui.components.IcListen
import com.hwb.aianswerer.ui.components.IcRecord
import com.hwb.aianswerer.ui.components.IcVision
import com.hwb.aianswerer.ui.components.QuickAction

/**
 * 构建悬浮窗 Window B（长按快捷面板）的动作列表与能力前置校验。
 */
internal class QuickActionFactory(
    private val context: Context,
    private val settings: SettingsService,
    private val viewModel: FloatingWindowViewModel,
    private val recorder: RecordingCoordinator,
    private val imageCollector: ImageCollector,
    private val isMediaProjectionReady: () -> Boolean,
    private val isShizukuReady: () -> Boolean,
    private val isRootCaptureReady: () -> Boolean = { false },
    private val isAudioListening: () -> Boolean = { false },
    private val onToggleAudioListening: () -> Unit = {},
    private val onSubmitAudioQuestion: () -> Unit = {}
) {

    fun buildQuickActions(): List<QuickAction> {
        val enabledModes = settings.quickModes.value
        val allActions = mutableListOf(
            AppConfig.QUICK_MODE_VLM to QuickAction(
                icon = IcVision,
                label = context.getString(R.string.float_quick_vlm),
                enabled = settings.visionEnabled.value,
                onClick = { toggleVision() }
            ),
            AppConfig.QUICK_MODE_SEARCH to QuickAction(
                icon = IcGlobe,
                label = context.getString(R.string.float_quick_search),
                enabled = settings.searchEnabled.value,
                onClick = { toggleSearch() }
            ),
            AppConfig.QUICK_MODE_THINKING to QuickAction(
                icon = IcBulb,
                label = context.getString(R.string.float_quick_reasoning),
                enabled = settings.reasoningEnabled.value,
                onClick = { toggleReasoning() }
            ),
            AppConfig.QUICK_MODE_MULTI_IMAGE to QuickAction(
                icon = IcImage,
                label = context.getString(R.string.float_quick_image),
                enabled = settings.imageEnabled.value,
                onClick = { toggleMultiImage() }
            ),
            AppConfig.QUICK_MODE_RECORD to QuickAction(
                icon = IcRecord,
                label = context.getString(R.string.float_quick_record),
                enabled = viewModel.isRecording.value,
                onClick = { toggleRecording() }
            ),
            AppConfig.QUICK_MODE_LISTEN to QuickAction(
                icon = IcListen,
                label = context.getString(
                    if (isAudioListening()) R.string.float_quick_listen_stop else R.string.float_quick_listen
                ),
                enabled = isAudioListening(),
                onClick = onToggleAudioListening
            ),
            AppConfig.QUICK_MODE_AUDIO_ASK to QuickAction(
                icon = IcAudioQuestion,
                label = context.getString(R.string.float_quick_ask_audio),
                enabled = isAudioListening(),
                onClick = onSubmitAudioQuestion
            )
        )
        if (settings.shizukuMode.value) {
            allActions.add(
                AppConfig.QUICK_MODE_FORCE_SHOT to QuickAction(
                    icon = IcDirectShot,
                    label = context.getString(R.string.float_quick_force_shot),
                    enabled = settings.shizukuForceVision.value,
                    onClick = { toggleShizukuForceShot() }
                )
            )
        }
        val visibleActions = allActions.filter { (modeId, _) ->
            when (modeId) {
                AppConfig.QUICK_MODE_LISTEN -> settings.audioAsrEnabled.value || isAudioListening()
                AppConfig.QUICK_MODE_AUDIO_ASK -> isAudioListening()
                else -> true
            }
        }
        val filtered = visibleActions.filter { (modeId, _) -> modeId in enabledModes }.map { it.second }
        return filtered.ifEmpty { visibleActions.map { it.second } }
    }

    private fun toggleVision() {
        val enabling = !settings.visionEnabled.value
        if (enabling) {
            if (!AppConfig.isVisionConfigValid()) {
                Toast.makeText(context, "请先在主页 VLM 模型中选择可用的视觉模型", Toast.LENGTH_SHORT).show()
                return
            }
            val ready = when (AppConfig.getCaptureChannel()) {
                CaptureChannel.ROOT -> isRootCaptureReady()
                CaptureChannel.SHIZUKU -> isShizukuReady()
                CaptureChannel.STANDARD -> isMediaProjectionReady()
            }
            if (!ready) {
                Toast.makeText(context, R.string.float_toggle_vlm_capture_unauthorized, Toast.LENGTH_SHORT).show()
                return
            }
        }
        settings.visionEnabled.value = !settings.visionEnabled.value
        AppConfig.saveVisionEnabled(settings.visionEnabled.value)
        val msg = if (settings.shizukuMode.value) {
            if (settings.visionEnabled.value) context.getString(R.string.float_toggle_shizuku_vlm_on)
            else context.getString(R.string.float_toggle_shizuku_vlm_off)
        } else {
            if (settings.visionEnabled.value) context.getString(R.string.float_toggle_vlm_on)
            else context.getString(R.string.float_toggle_vlm_off)
        }
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    private fun toggleSearch() {
        val enable = !settings.searchEnabled.value
        if (enable) {
            val providers = WebSearchStorage.getEnabledProviders()
            if (providers.isEmpty()) {
                Toast.makeText(context, R.string.float_toggle_search_no_provider, Toast.LENGTH_SHORT).show()
                return
            }
            if (AppConfig.getWebSearchProvider() == WebSearchSelection.DISABLED_PROVIDER) {
                Toast.makeText(context, R.string.float_toggle_search_select_provider, Toast.LENGTH_SHORT).show()
                return
            }
        }
        WebSearchStorage.saveSearchEnabled(enable)
        settings.searchEnabled.value = enable
        Toast.makeText(
            context,
            if (settings.searchEnabled.value) context.getString(R.string.float_toggle_search_on)
            else context.getString(R.string.float_toggle_search_off),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleReasoning() {
        settings.reasoningEnabled.value = !settings.reasoningEnabled.value
        AppConfig.saveReasoningEffort(settings.reasoningEnabled.value)
        Toast.makeText(
            context,
            if (settings.reasoningEnabled.value) context.getString(R.string.float_toggle_reasoning_on)
            else context.getString(R.string.float_toggle_reasoning_off),
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun toggleMultiImage() {
        viewModel.invalidateCaptureSession()
        if (viewModel.isImageCollecting.value) {
            imageCollector.stop()
            viewModel.isImageCollecting.value = false
            viewModel.isProcessingImages.value = imageCollector.isProcessing
            viewModel.isImageResultActive.value = true
            settings.imageEnabled.value = false
            Toast.makeText(context, context.getString(R.string.image_analyzing), Toast.LENGTH_SHORT).show()
        } else {
            if (recorder.isActive) {
                viewModel.stopRecording(recorder)
            }
            imageCollector.start()
            viewModel.resetFollowUpState()
            viewModel.isImageCollecting.value = true
            viewModel.imageCollectCount.value = 0
            viewModel.imageCaptureCount.value = 0
            viewModel.isImageResultActive.value = false
            viewModel.showAnswer.value = false
            viewModel.paginatedAnswers.value = emptyList()
            viewModel.statusMessage.value = context.getString(R.string.image_collection_start)
            settings.imageEnabled.value = true
            Toast.makeText(context, context.getString(R.string.image_collection_start), Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleRecording() {
        if (viewModel.isRecording.value) {
            viewModel.stopRecording(recorder)
        } else {
            if (viewModel.isImageCollecting.value) {
                imageCollector.cancel()
                viewModel.isImageCollecting.value = false
                viewModel.isProcessingImages.value = false
                viewModel.isImageResultActive.value = false
                settings.imageEnabled.value = false
            }
            viewModel.startRecording(recorder)
        }
    }

    private fun toggleShizukuForceShot() {
        settings.shizukuForceVision.value = !settings.shizukuForceVision.value
        AppConfig.saveShizukuForceVision(settings.shizukuForceVision.value)
        Toast.makeText(
            context,
            if (settings.shizukuForceVision.value) context.getString(R.string.float_toggle_force_shot_on)
            else context.getString(R.string.float_toggle_force_shot_off),
            Toast.LENGTH_SHORT
        ).show()
    }
}
