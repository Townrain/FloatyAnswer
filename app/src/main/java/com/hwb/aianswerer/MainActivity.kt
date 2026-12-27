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
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.ui.dialogs.LanguageSelectionDialog
import com.hwb.aianswerer.ui.dialogs.ModelSetupReminderDialog
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.theme.*

class MainActivity : BaseActivity() {

    private var isAnswerModeActive by mutableStateOf(false)
    private var showStopConfirmDialog by mutableStateOf(false)
    private var showShizukuFallbackDialog by mutableStateOf(false)
    private var shizukuFallbackStatus by mutableStateOf(ShizukuStatus.NOT_RUNNING)
    private var modeSyncVersion by mutableIntStateOf(0)
    private var screenCaptureResultCode: Int? = null
    private var screenCaptureData: Intent? = null
    private var selectedQuestionTypes by mutableStateOf<Set<String>>(emptySet())
    private var cropMode by mutableStateOf(AppConfig.CROP_MODE_FULL)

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
            startActivity(Intent(this, com.hwb.aianswerer.providers.ProviderSettingsActivity::class.java))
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
            if (screenCaptureResultCode != null) startAnswerMode(useShizuku = false)
            else proceedWithStartFlow()
        } else {
            Toast.makeText(this, getString(R.string.toast_permission_overlay_required), Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        selectedQuestionTypes = AppConfig.getQuestionTypes()
        cropMode = AppConfig.getCropMode()
        dialogQueue.checkAndQueueDialogs()

        setContent {
            val t = sandboxTheme()
            Box(Modifier.fillMaxSize()) {
                HomePage(
                    t = t,
                    onSettingsClick = { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) },
                    onStartClick = { checkAndRequestPermissions() },
                    isAnswerModeActive = isAnswerModeActive,
                    onStopClick = { showStopConfirmDialog = true },
                    modeSyncVersion = modeSyncVersion
                )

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

                // Shizuku unavailable / fallback dialog
                if (showShizukuFallbackDialog) {
                    val isInstalled = shizukuFallbackStatus == ShizukuStatus.NOT_RUNNING ||
                        shizukuFallbackStatus == ShizukuStatus.PERMISSION_REQUIRED ||
                        shizukuFallbackStatus == ShizukuStatus.UNSUPPORTED_VERSION
                    val dialogMsg = when (shizukuFallbackStatus) {
                        ShizukuStatus.NOT_INSTALLED ->
                            "当前设备未安装 Shizuku，无法启动 Shizuku 模式。是否切换回「默认模式」继续使用？"
                        ShizukuStatus.NOT_RUNNING ->
                            "Shizuku 服务尚未启动（重启手机后需在 Shizuku 内重新激活无线调试）。你可以前往启动 Shizuku，或临时切回默认模式继续。"
                        ShizukuStatus.UNSUPPORTED_VERSION ->
                            "当前 Shizuku 版本过低（需 v11 及以上）。请升级 Shizuku，或切回默认模式继续。"
                        else ->
                            "未获得 Shizuku 授权，请前往 Shizuku 应用允许 FloatyAnswer 授权，或切回默认模式继续。"
                    }
                    PremiumDialog(
                        onDismiss = { showShizukuFallbackDialog = false },
                        title = "Shizuku 暂不可用",
                        message = dialogMsg,
                        confirmText = if (isInstalled) "打开 Shizuku" else "切回默认模式",
                        onConfirm = {
                            showShizukuFallbackDialog = false
                            if (isInstalled) {
                                if (!ShizukuManager.openShizukuApp(this@MainActivity)) {
                                    Toast.makeText(this@MainActivity, "无法打开 Shizuku，请手动启动", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                AppConfig.saveShizukuMode(false)
                                modeSyncVersion++
                                proceedWithStartFlow()
                            }
                        },
                        dismissText = if (isInstalled) "切回默认模式" else stringResource(R.string.button_cancel),
                        onDismissAction = {
                            showShizukuFallbackDialog = false
                            if (isInstalled) {
                                AppConfig.saveShizukuMode(false)
                                modeSyncVersion++
                                proceedWithStartFlow()
                            }
                        }
                    )
                }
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

        // Shizuku 模式：跳过 MediaProjection 录屏弹窗，校验 Shizuku 运行与授权后直接启动
        if (AppConfig.isShizukuModeEnabled()) {
            val status = ShizukuManager.refreshStatus(this)
            when (status) {
                ShizukuStatus.READY -> startAnswerMode(useShizuku = true)
                ShizukuStatus.PERMISSION_REQUIRED -> {
                    val requested = ShizukuManager.requestPermission(this) { granted ->
                        runOnUiThread {
                            if (granted) {
                                startAnswerMode(useShizuku = true)
                            } else {
                                shizukuFallbackStatus = ShizukuManager.refreshStatus(this)
                                showShizukuFallbackDialog = true
                            }
                        }
                    }
                    if (!requested) {
                        shizukuFallbackStatus = ShizukuStatus.PERMISSION_REQUIRED
                        showShizukuFallbackDialog = true
                    }
                }
                else -> {
                    shizukuFallbackStatus = status
                    showShizukuFallbackDialog = true
                }
            }
            return
        }

        // 默认模式 + 纯无障碍读屏（未开启 VLM）：无需弹 MediaProjection 录屏授权
        if (AppConfig.isAccessibilityCaptureMode() && !AppConfig.isVisionEnabled()) {
            startAnswerMode(useShizuku = false)
            return
        }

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

    private fun startAnswerMode(useShizuku: Boolean = false) {
        if (!useShizuku && AppConfig.isAccessibilityCaptureMode() && !ScreenReaderService.isActive) {
            Toast.makeText(this, getString(R.string.accessibility_service_not_enabled), Toast.LENGTH_LONG).show()
            return
        }
        // Re-read settings in case user changed them on HomePage
        selectedQuestionTypes = AppConfig.getQuestionTypes()
        cropMode = AppConfig.getCropMode()
        val intent = Intent(this, FloatingWindowService::class.java).apply {
            if (!useShizuku) {
                val resultCode = screenCaptureResultCode
                val data = screenCaptureData
                if (resultCode != null && data != null) {
                    putExtra("resultCode", resultCode)
                    putExtra("data", data)
                }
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
