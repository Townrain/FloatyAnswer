package com.hwb.aianswerer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.models.AudioSourceType
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.theme.AIAnswererTheme
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.theme.themeBackdrop

/** Visible user-initiated permission handoff for audio capture and microphone FGS startup. */
class AudioCaptureSetupActivity : BaseActivity() {

    companion object {
        const val EXTRA_START_RECORDING = "extra_start_recording"
        const val EXTRA_AUTO_START = "extra_auto_start"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val isStartingAudio = mutableStateOf(false)
    private var autoStartTriggered = false
    private val startTimeout = Runnable {
        if (isFinishing || isDestroyed) return@Runnable
        isStartingAudio.value = false
        Toast.makeText(this, R.string.audio_start_timed_out, Toast.LENGTH_LONG).show()
        finish()
    }
    private val startResultReceiver = object : ResultReceiver(mainHandler) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            mainHandler.removeCallbacks(startTimeout)
            if (isFinishing || isDestroyed) return
            isStartingAudio.value = false
            if (resultCode == FloatingWindowService.AUDIO_START_RESULT_OK) {
                finish()
                return
            }
            val message = resultData?.getString(FloatingWindowService.EXTRA_AUDIO_START_ERROR)
                ?.takeIf { it.isNotBlank() }
                ?: getString(R.string.audio_microphone_fgs_denied)
            Toast.makeText(this@AudioCaptureSetupActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) continueSetup() else finishWithMessage(R.string.audio_permission_denied)
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startAudioService(result.resultCode, result.data)
        } else {
            finishWithMessage(R.string.audio_projection_denied)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        syncStealthWindowFlag()
        if (!FloatingWindowService.isRunning) {
            finishWithMessage(R.string.audio_service_not_running)
            return
        }
        val showPrivilegedProjectionNotice =
            AppConfig.getCaptureChannel() != CaptureChannel.STANDARD &&
                AppConfig.getAudioSourceType() == AudioSourceType.PLAYBACK_CAPTURE
        setContent {
            AIAnswererTheme {
                val t = sandboxTheme()
                val starting = isStartingAudio.value
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .themeBackdrop(t)
                        .systemBarsPadding()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    V19Card(t = t, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(
                                text = stringResource(R.string.audio_setup_title),
                                style = DW.TitleMedium.copy(
                                    color = t.ob,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp
                                )
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = stringResource(R.string.audio_setup_explanation),
                                style = DW.BodyMedium.copy(color = t.osv, lineHeight = 20.sp)
                            )
                            if (showPrivilegedProjectionNotice) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = stringResource(R.string.audio_setup_privileged_projection_warning),
                                    style = DW.BodySmall.copy(color = t.err, lineHeight = 18.sp)
                                )
                            }
                            Spacer(Modifier.height(18.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(Modifier.weight(1f)) {
                                    V19ActionButton(
                                        text = stringResource(R.string.button_cancel),
                                        t = t,
                                        enabled = !starting,
                                        onClick = { finish() }
                                    )
                                }
                                Box(Modifier.weight(1f)) {
                                    V19ActionButton(
                                        text = stringResource(
                                            if (starting) R.string.audio_setup_starting
                                            else R.string.audio_setup_continue
                                        ),
                                        t = t,
                                        primary = true,
                                        enabled = !starting,
                                        onClick = { beginSetup() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun beginSetup() {
        if (isStartingAudio.value) return
        if (!FloatingWindowService.isRunning) {
            finishWithMessage(R.string.audio_service_not_running)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            continueSetup()
        }
    }

    private fun continueSetup() {
        if (AppConfig.getAudioSourceType() == AudioSourceType.PLAYBACK_CAPTURE &&
            !FloatingWindowService.isAudioProjectionAuthorized
        ) {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
            return
        }
        startAudioService(null, null)
    }

    private fun startAudioService(resultCode: Int?, data: Intent?) {
        if (!FloatingWindowService.isRunning) {
            finishWithMessage(R.string.audio_service_not_running)
            return
        }
        val intent = Intent(this, FloatingWindowService::class.java).apply {
            action = FloatingWindowService.ACTION_START_AUDIO
            putExtra(
                FloatingWindowService.EXTRA_AUDIO_START_RECORDING,
                this@AudioCaptureSetupActivity.intent?.getBooleanExtra(EXTRA_START_RECORDING, true) ?: true
            )
            putExtra(FloatingWindowService.EXTRA_AUDIO_START_RESULT_RECEIVER, startResultReceiver)
            if (resultCode != null && data != null) {
                putExtra("resultCode", resultCode)
                putExtra("data", data)
            }
        }
        try {
            isStartingAudio.value = true
            ContextCompat.startForegroundService(this, intent)
            mainHandler.removeCallbacks(startTimeout)
            mainHandler.postDelayed(startTimeout, 15_000L)
        } catch (e: Exception) {
            isStartingAudio.value = false
            Toast.makeText(this, getString(R.string.audio_start_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        autoStartTriggered = false
    }

    override fun onResume() {
        super.onResume()
        syncStealthWindowFlag()
        if (!autoStartTriggered && shouldAutoStart()) {
            autoStartTriggered = true
            beginSetup()
        }
    }

    private fun shouldAutoStart(): Boolean {
        if (intent?.getBooleanExtra(EXTRA_AUTO_START, false) != true) return false
        val hasRecordPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasRecordPermission) return false
        val source = AppConfig.getAudioSourceType()
        if (source == AudioSourceType.PLAYBACK_CAPTURE && !FloatingWindowService.isAudioProjectionAuthorized) {
            return false
        }
        val showPrivilegedProjectionNotice =
            AppConfig.getCaptureChannel() != CaptureChannel.STANDARD &&
                source == AudioSourceType.PLAYBACK_CAPTURE
        return !showPrivilegedProjectionNotice
    }

    private fun syncStealthWindowFlag() {
        if (AppConfig.isStealthModeEnabled()) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(startTimeout)
        super.onDestroy()
    }

    private fun finishWithMessage(messageId: Int) {
        if (isFinishing || isDestroyed) return
        Toast.makeText(this, messageId, Toast.LENGTH_LONG).show()
        finish()
    }
}
