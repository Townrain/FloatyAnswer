package com.hwb.aianswerer.ui.pages.extensions

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.api.asr.AsrDiagnostics
import com.hwb.aianswerer.R
import com.hwb.aianswerer.models.AsrEngineMode
import com.hwb.aianswerer.models.AudioSourceType
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.pages.models.ModelConfigField
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.themeBackdrop
import kotlinx.coroutines.launch

@Composable
fun AsrDetailPage(
    t: Th,
    onBack: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var recordAudioPermissionGranted by remember {
        mutableStateOf(
            isPreview || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        recordAudioPermissionGranted = granted
        if (!granted) Toast.makeText(context, R.string.audio_permission_denied, Toast.LENGTH_SHORT).show()
    }
    val currentRefreshPermission by rememberUpdatedState {
        recordAudioPermissionGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) currentRefreshPermission()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var enabled by remember { mutableStateOf(if (isPreview) false else AppConfig.isAudioAsrEnabled()) }
    var endpoint by remember { mutableStateOf(if (isPreview) "https://api.openai.com/v1/chat/completions" else AppConfig.getAsrEndpoint()) }
    var apiKey by remember { mutableStateOf(if (isPreview) "" else AppConfig.getAsrApiKey()) }
    var modelId by remember { mutableStateOf(if (isPreview) "whisper-1" else AppConfig.getAsrModelId()) }
    var languageHint by remember { mutableStateOf(if (isPreview) "" else AppConfig.getAsrLanguageHint()) }
    var sourceType by remember { mutableStateOf(if (isPreview) AudioSourceType.PLAYBACK_CAPTURE else AppConfig.getAudioSourceType()) }
    var engineMode by remember { mutableStateOf(if (isPreview) AsrEngineMode.CLOUD_OPENAI else AppConfig.getAsrEngineMode()) }
    var autoAnswer by remember { mutableStateOf(if (isPreview) false else AppConfig.isAudioAutoAnswerEnabled()) }
    var questionMode by remember { mutableStateOf(if (isPreview) false else AppConfig.isAudioQuestionModeEnabled()) }
    var hasUnsavedChanges by remember { mutableStateOf(false) }
    var isTestingConnection by remember { mutableStateOf(false) }
    var testRequestSeq by remember { mutableIntStateOf(0) }
    var connectionTestMessage by remember { mutableStateOf<String?>(null) }
    var connectionTestSucceeded by remember { mutableStateOf<Boolean?>(null) }
    val coroutineScope = rememberCoroutineScope()

    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    fun notifyFloatingService() {
        runCatching {
            context.sendBroadcast(
                Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(context.packageName)
            )
        }
    }

    fun invalidateConnectionTest() {
        testRequestSeq++
        isTestingConnection = false
        connectionTestMessage = null
        connectionTestSucceeded = null
    }

    fun saveSettings(targetEnabled: Boolean = enabled, showSuccessToast: Boolean = true): Boolean {
        if (isPreview) return true
        if (endpoint.isNotBlank() || (targetEnabled && engineMode == AsrEngineMode.CLOUD_OPENAI)) {
            AsrDiagnostics.validateEndpoint(endpoint)?.let { validationError ->
                Toast.makeText(context, validationError, Toast.LENGTH_LONG).show()
                return false
            }
        }
        return try {
            if (apiKey.isNotBlank() && !AppConfig.isAsrKeySecureStorageAvailable()) {
                throw IllegalStateException(context.getString(R.string.asr_detail_key_not_saved))
            }
            AppConfig.saveAsrSettings(
                endpoint = endpoint,
                apiKey = apiKey,
                modelId = modelId,
                languageHint = languageHint,
                source = sourceType,
                engineMode = engineMode,
                autoAnswerEnabled = autoAnswer,
                questionModeEnabled = questionMode,
                enabled = targetEnabled
            )
            enabled = targetEnabled
            hasUnsavedChanges = false
            notifyFloatingService()
            if (showSuccessToast) {
                Toast.makeText(context, R.string.asr_detail_saved, Toast.LENGTH_SHORT).show()
            }
            true
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: context.getString(R.string.asr_detail_save_failed), Toast.LENGTH_LONG).show()
            false
        }
    }

    Column(Modifier.fillMaxSize().themeBackdrop(t)) {
        ExtensionSubpageTopHeader(
            title = stringResource(R.string.asr_detail_title),
            checked = enabled,
            t = t,
            onBack = onBack,
            onCheckedChange = { next ->
                if (isPreview) {
                    enabled = next
                } else if (next && hasUnsavedChanges) {
                    saveSettings(targetEnabled = true, showSuccessToast = true)
                } else {
                    enabled = next
                    AppConfig.saveAudioAsrEnabled(next)
                    notifyFloatingService()
                }
            }
        )

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 24.dp + navBottom),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            V19Card(t = t) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(stringResource(R.string.asr_detail_service_config), style = DW.LabelLarge.copy(color = t.ob, fontSize = 14.sp))
                    if (hasUnsavedChanges) V19MicroBadge(stringResource(R.string.asr_detail_unsaved), t, tone = BadgeTone.WARN)
                }
                Spacer(Modifier.height(10.dp))
                ModelConfigField(
                    t = t,
                    label = stringResource(R.string.asr_detail_endpoint_label),
                    hint = stringResource(R.string.asr_detail_endpoint_hint),
                    value = endpoint,
                    onValueChange = {
                        endpoint = it
                        hasUnsavedChanges = true
                        invalidateConnectionTest()
                    }
                )
                Spacer(Modifier.height(10.dp))
                ModelConfigField(
                    t = t,
                    label = stringResource(R.string.asr_detail_key_label),
                    hint = stringResource(R.string.asr_detail_key_hint),
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        hasUnsavedChanges = true
                        invalidateConnectionTest()
                    },
                    isPassword = true
                )
                Spacer(Modifier.height(8.dp))
                V19ActionButton(
                    text = stringResource(
                        if (isTestingConnection) R.string.asr_detail_testing_connection
                        else R.string.asr_detail_test_connection
                    ),
                    t = t,
                    enabled = !isPreview && !isTestingConnection && endpoint.isNotBlank() &&
                        engineMode == AsrEngineMode.CLOUD_OPENAI,
                    onClick = {
                        val seq = ++testRequestSeq
                        val targetEndpoint = endpoint.trim()
                        val targetKey = apiKey.trim()
                        isTestingConnection = true
                        connectionTestMessage = null
                        connectionTestSucceeded = null
                        coroutineScope.launch {
                            val result = AsrDiagnostics.testConnectivity(targetEndpoint, targetKey)
                            if (seq != testRequestSeq) return@launch
                            connectionTestSucceeded = result.isSuccess
                            connectionTestMessage = result.fold(
                                onSuccess = { latency -> context.getString(R.string.asr_detail_connection_success, latency) },
                                onFailure = { error -> context.getString(R.string.asr_detail_connection_failure, error.message.orEmpty()) }
                            )
                            isTestingConnection = false
                        }
                    }
                )
                connectionTestMessage?.let { message ->
                    Text(
                        text = message,
                        style = DW.LabelSmall.copy(color = if (connectionTestSucceeded == true) t.ok else t.err)
                    )
                }
                Spacer(Modifier.height(10.dp))
                ModelConfigField(
                    t = t,
                    label = stringResource(R.string.asr_detail_model_label),
                    hint = stringResource(R.string.asr_detail_model_hint),
                    value = modelId,
                    onValueChange = { modelId = it; hasUnsavedChanges = true }
                )
                Spacer(Modifier.height(10.dp))
                ModelConfigField(
                    t = t,
                    label = stringResource(R.string.asr_detail_language_label),
                    hint = stringResource(R.string.asr_detail_language_hint),
                    value = languageHint,
                    onValueChange = { languageHint = it; hasUnsavedChanges = true }
                )
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.asr_detail_engine_label), style = DW.LabelSmall.copy(color = t.osv))
                Spacer(Modifier.height(6.dp))
                V19SegmentedBar(
                    options = listOf(
                        SegmentOption(AsrEngineMode.CLOUD_OPENAI, stringResource(R.string.asr_detail_engine_cloud)),
                        SegmentOption(AsrEngineMode.LOCAL_SHERPA, stringResource(R.string.asr_detail_engine_local))
                    ),
                    selected = engineMode,
                    t = t,
                    onSelect = {
                        engineMode = it
                        hasUnsavedChanges = true
                        invalidateConnectionTest()
                    }
                )
                if (engineMode == AsrEngineMode.LOCAL_SHERPA) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.asr_detail_local_unavailable),
                        style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp)
                    )
                }
            }

            V19Card(t = t) {
                Text(stringResource(R.string.asr_detail_capture_answer), style = DW.LabelLarge.copy(color = t.ob, fontSize = 14.sp))
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(
                        if (recordAudioPermissionGranted) R.string.asr_detail_permission_granted
                        else R.string.asr_detail_permission_required
                    ),
                    style = DW.LabelSmall.copy(color = if (recordAudioPermissionGranted) t.ok else t.err, fontSize = 11.sp)
                )
                if (!recordAudioPermissionGranted) {
                    Spacer(Modifier.height(8.dp))
                    V19ActionButton(
                        text = stringResource(R.string.asr_detail_permission_request),
                        t = t,
                        enabled = !isPreview,
                        onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.asr_detail_permission_settings),
                        modifier = Modifier.clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            }
                        },
                        style = DW.LabelSmall.copy(color = t.p, fontSize = 11.sp)
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(stringResource(R.string.asr_detail_source_label), style = DW.LabelSmall.copy(color = t.osv))
                Spacer(Modifier.height(6.dp))
                V19SegmentedBar(
                    options = listOf(
                        SegmentOption(AudioSourceType.PLAYBACK_CAPTURE, stringResource(R.string.asr_detail_source_playback)),
                        SegmentOption(AudioSourceType.MICROPHONE, stringResource(R.string.asr_detail_source_microphone))
                    ),
                    selected = sourceType,
                    t = t,
                    onSelect = { sourceType = it; hasUnsavedChanges = true }
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.asr_detail_capture_info),
                    style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp, lineHeight = 15.sp)
                )
                Spacer(Modifier.height(12.dp))
                PreferenceSwitchRow(
                    title = stringResource(R.string.asr_detail_auto_answer),
                    description = stringResource(R.string.asr_detail_auto_answer_desc),
                    checked = autoAnswer,
                    t = t,
                    onCheckedChange = { autoAnswer = it; hasUnsavedChanges = true }
                )
                Spacer(Modifier.height(10.dp))
                PreferenceSwitchRow(
                    title = stringResource(R.string.asr_detail_question_mode),
                    description = stringResource(R.string.asr_detail_question_mode_desc),
                    checked = questionMode,
                    t = t,
                    onCheckedChange = { questionMode = it; hasUnsavedChanges = true }
                )
            }

            if (!isPreview && !AppConfig.isAsrKeySecureStorageAvailable()) {
                V19Card(t = t) {
                    Text(
                        stringResource(R.string.asr_detail_secure_storage_error),
                        style = DW.BodySmall.copy(color = t.ac)
                    )
                }
            }

            V19ActionButton(
                text = stringResource(R.string.asr_detail_save),
                t = t,
                onClick = { saveSettings() },
                primary = true,
                enabled = hasUnsavedChanges || isPreview
            )
        }
    }
}

@Composable
private fun PreferenceSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    t: Th,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = DW.BodyMedium.copy(color = t.ob))
            Spacer(Modifier.height(2.dp))
            Text(description, style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp))
        }
        V19Switch(checked = checked, t = t, onCheckedChange = onCheckedChange)
    }
}
