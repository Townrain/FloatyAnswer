package com.hwb.aianswerer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.providers.ProviderSettingsActivity
import com.hwb.aianswerer.providers.WebSearchSettingsActivity
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.ui.dialogs.LanguageSelectionDialog
import com.hwb.aianswerer.ui.dialogs.ModelSetupReminderDialog
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.AppTabsHost
import com.hwb.aianswerer.ui.pages.AboutPage
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.pages.ModelsHubPage
import com.hwb.aianswerer.ui.pages.SettingsPage
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STATE_APP_TAB = "state_app_tab"

class MainActivity : BaseActivity() {

    private var isAnswerModeActive by mutableStateOf(false)
    private var showStopConfirmDialog by mutableStateOf(false)
    private var screenCaptureResultCode: Int? = null
    private var screenCaptureData: Intent? = null
    private var selectedQuestionTypes by mutableStateOf<Set<String>>(emptySet())
    private var cropMode by mutableStateOf(AppConfig.CROP_MODE_FULL)
    private var appTab by mutableStateOf(AppTab.HOME)

    // Dialog state
    private var showLanguageDialog by mutableStateOf(false)
    private var showModelSetupDialog by mutableStateOf(false)
    private val dialogQueue = DialogQueue(
        showLanguageDialog = { showLanguageDialog },
        setShowLanguageDialog = { showLanguageDialog = it },
        showModelSetupDialog = { showModelSetupDialog },
        setShowModelSetupDialog = { showModelSetupDialog = it },
        restartActivity = {
            val intent = Intent(this, MainActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
        },
        navigateToSettings = {
            appTab = AppTab.MODELS
        }
    )

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            screenCaptureResultCode = result.resultCode
            screenCaptureData = result.data
            if (checkOverlayPermission()) startAnswerMode()
            else requestOverlayPermission()
        } else {
            Toast.makeText(this, getString(R.string.toast_permission_capture_required), Toast.LENGTH_LONG).show()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        // Whether the user grants or denies, continue the start flow. If denied,
        // NotificationHelper.ensurePermission already logs a warning and the foreground
        // service may be killed by the system after a timeout — but we don't block.
        proceedWithStartFlow()
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (checkOverlayPermission()) {
            if (screenCaptureResultCode != null) startAnswerMode()
            else requestScreenCapturePermission()
        } else {
            Toast.makeText(this, getString(R.string.toast_permission_overlay_required), Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString(STATE_APP_TAB)?.let { name ->
            AppTab.entries.firstOrNull { it.name == name }?.let { appTab = it }
        }

        selectedQuestionTypes = AppConfig.getQuestionTypes()
        cropMode = AppConfig.getCropMode()
        dialogQueue.checkAndQueueDialogs()

        setContent {
            val t = sandboxTheme()
            BackHandler(enabled = appTab != AppTab.HOME) { appTab = AppTab.HOME }
            Box(Modifier.fillMaxSize()) {
                AppTabsHost(t, appTab, { appTab = it }) { tab, bottomInset ->
                    when (tab) {
                        AppTab.HOME -> HomePage(
                            t = t,
                            onStartClick = { checkAndRequestPermissions() },
                            isAnswerModeActive = isAnswerModeActive,
                            onStopClick = { showStopConfirmDialog = true },
                            bottomInset = bottomInset
                        )
                        AppTab.MODELS -> ModelsHubPage(
                            t = t,
                            onModelsClick = {
                                startActivity(Intent(this@MainActivity, ProviderSettingsActivity::class.java))
                            },
                            onWebSearchClick = {
                                startActivity(Intent(this@MainActivity, WebSearchSettingsActivity::class.java))
                            },
                            bottomInset = bottomInset
                        )
                        AppTab.SETTINGS -> SettingsPage(
                            t = t,
                            onExportLogs = { exportLogsForShare() },
                            bottomInset = bottomInset
                        )
                        AppTab.ABOUT -> AboutPage(t = t, bottomInset = bottomInset)
                    }
                }

                // Stop confirmation dialog
                if (showStopConfirmDialog) {
                    PremiumDialog(
                        onDismiss = { showStopConfirmDialog = false },
                        title = stringResource(R.string.stop_confirm_title),
                        message = stringResource(R.string.stop_confirm_message),
                        confirmText = stringResource(R.string.button_stop_mode),
                        onConfirm = { showStopConfirmDialog = false; stopAnswerMode() },
                        dismissText = stringResource(R.string.button_cancel),
                        onDismissAction = { showStopConfirmDialog = false }
                    )
                }

                // Language dialog
                if (showLanguageDialog) {
                    LanguageSelectionDialog(
                        onDismiss = { dialogQueue.dismissLanguageDialog() },
                        onLanguageConfirmed = { dialogQueue.handleLanguageConfirmed() }
                    )
                }

                // Model setup dialog
                if (showModelSetupDialog) {
                    ModelSetupReminderDialog(
                        onDismiss = { dialogQueue.dismissModelSetupDialog() },
                        onGoToSettings = { dialogQueue.navigateToModelSettings() }
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_APP_TAB, appTab.name)
    }

    private suspend fun exportLogsForShare(): Boolean = withContext(Dispatchers.IO) {
        val zipFile = AppLog.exportLogsZip()
        if (zipFile == null || !zipFile.exists() || zipFile.length() == 0L) {
            false
        } else {
            try {
                val uri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "${this@MainActivity.packageName}.fileprovider",
                    zipFile
                )
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/zip"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    startActivity(Intent.createChooser(shareIntent, getString(R.string.debug_log_share_title)))
                }
                true
            } catch (e: Exception) {
                AppLog.e("Settings", "share logs failed", e)
                false
            }
        }
    }

    private fun checkAndRequestPermissions() {
        if (!AppConfig.isApiConfigValid()) {
            Toast.makeText(this, getString(R.string.toast_model_not_configured), Toast.LENGTH_LONG).show()
            if (!dialogQueue.queue.contains(DialogQueue.DIALOG_MODEL_SETUP)) {
                dialogQueue.queue.add(DialogQueue.DIALOG_MODEL_SETUP)
                dialogQueue.processDialogQueue()
            }
            return
        }
        // Android 13+ requires POST_NOTIFICATIONS as a runtime permission. Request it
        // before starting the foreground service, otherwise the persistent notification
        // is silently suppressed and the service may be killed after a timeout.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        proceedWithStartFlow()
    }

    private fun proceedWithStartFlow() {
        if (!checkOverlayPermission()) { requestOverlayPermission(); return }
        requestScreenCapturePermission()
    }

    private fun checkOverlayPermission(): Boolean = Settings.canDrawOverlays(this)

    private fun requestOverlayPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
        overlayPermissionLauncher.launch(intent)
    }

    private fun requestScreenCapturePermission() {
        val screenCaptureManager = ScreenCaptureManager(this)
        screenCaptureLauncher.launch(screenCaptureManager.createScreenCaptureIntent())
    }

    private fun startAnswerMode() {
        if (AppConfig.isAccessibilityCaptureMode() && !ScreenReaderService.isActive) {
            Toast.makeText(this, getString(R.string.accessibility_service_not_enabled), Toast.LENGTH_LONG).show()
            return
        }
        // Re-read settings in case user changed them on HomePage
        selectedQuestionTypes = AppConfig.getQuestionTypes()
        cropMode = AppConfig.getCropMode()
        val intent = Intent(this, FloatingWindowService::class.java).apply {
            val resultCode = screenCaptureResultCode
            val data = screenCaptureData
            if (resultCode != null && data != null) {
                putExtra("resultCode", resultCode)
                putExtra("data", data)
            }
            putStringArrayListExtra("questionTypes", ArrayList(selectedQuestionTypes))
            putExtra("cropMode", cropMode)
        }
        try {
            startForegroundService(intent)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_mode_start_failed, e.message ?: ""), Toast.LENGTH_LONG).show()
            return
        }
        isAnswerModeActive = true
        Toast.makeText(this, getString(R.string.toast_mode_started), Toast.LENGTH_SHORT).show()
        requestBatteryOptimizationExemption()
        moveTaskToBack(true)
    }

    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                AppLog.w("Cannot open battery optimization directly: ${e.message}")
            }
        }
    }

    private fun stopAnswerMode() {
        stopService(Intent(this, FloatingWindowService::class.java))
        isAnswerModeActive = false
        screenCaptureResultCode = null
        screenCaptureData = null
        Toast.makeText(this, getString(R.string.toast_mode_stopped), Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        if (isAnswerModeActive != FloatingWindowService.isRunning) {
            isAnswerModeActive = FloatingWindowService.isRunning
            if (!FloatingWindowService.isRunning) {
                screenCaptureResultCode = null
                screenCaptureData = null
            }
        }
        // 通知悬浮窗刷新设置
        if (FloatingWindowService.isRunning) {
            sendBroadcast(Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(packageName))
        }
    }
}
