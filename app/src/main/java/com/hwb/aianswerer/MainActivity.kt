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
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.ui.dialogs.LanguageSelectionDialog
import com.hwb.aianswerer.ui.dialogs.ModelSetupReminderDialog
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.AppTabsHost
import com.hwb.aianswerer.ui.navigation.isolateTabPageWhenInactive
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import com.hwb.aianswerer.ui.pages.AboutPage
import com.hwb.aianswerer.ui.pages.ExtensionsPage
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.pages.SettingsPage
import com.hwb.aianswerer.ui.pages.extensions.McpServerDetailPage
import com.hwb.aianswerer.ui.pages.extensions.SearchProviderDetailPage
import com.hwb.aianswerer.ui.pages.models.ModelsTabPage
import com.hwb.aianswerer.ui.pages.models.ProviderDetailPage
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val STATE_APP_TAB = "state_app_tab"

/**
 * 设置页修改的隐身/自动展开/悬浮窗外观等参数需要运行中的悬浮窗立即重读。
 * 从「设置」切到其他底部标签且悬浮窗正在运行时触发刷新广播；其余切换不触发。
 */
internal fun shouldNotifyFloatingWindowOnTabSwitch(
    floatingWindowRunning: Boolean,
    fromTab: AppTab,
    toTab: AppTab
): Boolean = floatingWindowRunning && fromTab == AppTab.SETTINGS && toTab != AppTab.SETTINGS

private sealed interface MainSubpage {
    data object About : MainSubpage
    data class ProviderDetail(val providerId: String) : MainSubpage
    data class SearchDetail(val searchProviderId: String) : MainSubpage
    data class McpDetail(val mcpServerId: String) : MainSubpage
}

@Composable
private fun DetailFocusPane(page: MainSubpage?, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val title = stringResource(R.string.detail_pane_title)
    LaunchedEffect(page) {
        if (page != null) {
            focusManager.clearFocus(force = true)
            withFrameNanos { }
            focusRequester.requestFocus()
        }
    }
    Box(
        Modifier.fillMaxSize()
            .isolateTabPageWhenInactive(page == null)
            .semantics { paneTitle = title }
            .focusRequester(focusRequester)
            .focusGroup()
    ) { content() }
}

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
    private var appTab by mutableStateOf(AppTab.HOME)
    private var activeSubpage by mutableStateOf<MainSubpage?>(null)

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
            activeSubpage = null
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
            if (screenCaptureResultCode != null) startAnswerMode(useShizuku = false)
            else proceedWithStartFlow()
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
            // 静止的目标调色板：主题过渡期间只让当前可见页逐帧渐变，其余常驻页保持最终配色不跟着重组
            val restingT = ThemeManager.getTargetTheme()
            // 深浅色外观实时切换时同步更新系统状态栏与导航栏图标明暗
            DisposableEffect(t.isLight) {
                enableEdgeToEdge(
                    statusBarStyle = if (t.isLight) {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (t.isLight) {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }
            var lastSubpage by remember { mutableStateOf<MainSubpage?>(null) }
            if (activeSubpage != null) lastSubpage = activeSubpage

            val subpageVisibility = updateTransition(activeSubpage != null, label = "Main subpage")
            val tabsCovered = subpageVisibility.currentState || subpageVisibility.targetState || subpageVisibility.isRunning
            BackHandler(enabled = tabsCovered || appTab != AppTab.HOME) {
                if (activeSubpage != null) activeSubpage = null
                else if (!tabsCovered) onAppTabSelected(AppTab.HOME)
            }
            CompositionLocalProvider(LocalIsDarkMode provides !t.isLight) {
                Box(Modifier.fillMaxSize()) {
                AppTabsHost(
                    t, appTab, { onAppTabSelected(it) },
                    coveredByDetail = tabsCovered,
                    restingTheme = restingT
                ) { tab, bottomInset, pageT ->
                    when (tab) {
                        AppTab.HOME -> HomePage(
                            t = pageT,
                            onStartClick = { checkAndRequestPermissions() },
                            isAnswerModeActive = isAnswerModeActive,
                            onStopClick = { showStopConfirmDialog = true },
                            onNavigateTab = { onAppTabSelected(it) },
                            bottomInset = bottomInset,
                            modeSyncVersion = modeSyncVersion
                        )
                        AppTab.MODELS -> ModelsTabPage(
                            t = pageT,
                            onOpenProviderDetail = { id ->
                                activeSubpage = MainSubpage.ProviderDetail(id)
                            },
                            bottomInset = bottomInset
                        )
                        AppTab.EXTENSIONS -> ExtensionsPage(
                            t = pageT,
                            onOpenSearchDetail = { id ->
                                activeSubpage = MainSubpage.SearchDetail(id)
                            },
                            onOpenMcpDetail = { id ->
                                activeSubpage = MainSubpage.McpDetail(id)
                            },
                            bottomInset = bottomInset
                        )
                        AppTab.SETTINGS -> SettingsPage(
                            t = pageT,
                            onExportLogs = { exportLogsForShare() },
                            onOpenAbout = { activeSubpage = MainSubpage.About },
                            onLanguageChanged = { recreate() },
                            bottomInset = bottomInset
                        )
                    }
                }

                // Unified full-screen slide-in subpage stack (covers bottom liquid glass tab bar cleanly)
                subpageVisibility.AnimatedVisibility(
                    visible = { it },
                    enter = slideInHorizontally(initialOffsetX = { it }),
                    exit = slideOutHorizontally(targetOffsetX = { it })
                ) {
                    DetailFocusPane(activeSubpage) {
                      when (val page = activeSubpage ?: lastSubpage) {
                        is MainSubpage.About -> AboutPage(
                            t = t,
                            onBack = { activeSubpage = null }
                        )
                        is MainSubpage.ProviderDetail -> ProviderDetailPage(
                            t = t,
                            providerId = page.providerId,
                            onBack = { activeSubpage = null }
                        )
                        is MainSubpage.SearchDetail -> SearchProviderDetailPage(
                            t = t,
                            searchProviderId = page.searchProviderId,
                            onBack = { activeSubpage = null }
                        )
                        is MainSubpage.McpDetail -> McpServerDetailPage(
                            t = t,
                            mcpServerId = page.mcpServerId,
                            onBack = { activeSubpage = null }
                        )
                        null -> Unit
                      }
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
        notifyFloatingWindowSettingsChanged()
    }

    /**
     * 通知运行中的悬浮窗重读设置（隐身 / 自动展开 / 按钮大小 / 透明度等）。
     * onResume 与从「设置」切到其他 tab 时复用同一逻辑，避免两处行为漂移。
     */
    private fun notifyFloatingWindowSettingsChanged() {
        if (!FloatingWindowService.isRunning) return
        try {
            sendBroadcast(Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(packageName))
        } catch (e: Exception) {
            AppLog.w("MainActivity", "Failed to broadcast refresh settings: ${e.message}")
        }
    }

    /** 底部标签切换：从「设置」离开时，让运行中的悬浮窗读取刚修改的新设置。 */
    private fun onAppTabSelected(newTab: AppTab) {
        activeSubpage = null
        val previousTab = appTab
        appTab = newTab
        if (shouldNotifyFloatingWindowOnTabSwitch(FloatingWindowService.isRunning, previousTab, newTab)) {
            notifyFloatingWindowSettingsChanged()
        }
    }
}
