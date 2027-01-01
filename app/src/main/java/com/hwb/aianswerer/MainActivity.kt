package com.hwb.aianswerer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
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
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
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
import com.hwb.aianswerer.bank.LocalBankReadiness
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.capture.root.RootCaptureAccess
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.CaptureChannel
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.utils.AppLog
import com.hwb.aianswerer.ui.dialogs.LanguageSelectionDialog
import com.hwb.aianswerer.ui.dialogs.ModelSetupReminderDialog
import com.hwb.aianswerer.ui.navigation.AppTab
import com.hwb.aianswerer.ui.navigation.AppTabsHost
import com.hwb.aianswerer.ui.navigation.PredictiveBackAnimationHandler
import com.hwb.aianswerer.ui.navigation.SubpageTransitionHost
import com.hwb.aianswerer.ui.navigation.SubpageTransitionState
import com.hwb.aianswerer.ui.navigation.isolateTabPageWhenInactive
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.lifecycleScope
import com.hwb.aianswerer.ui.pages.AboutPage
import com.hwb.aianswerer.ui.pages.ExtensionsPage
import com.hwb.aianswerer.ui.pages.HomePage
import com.hwb.aianswerer.ui.pages.SettingsPage
import com.hwb.aianswerer.ui.pages.extensions.BankImportPage
import com.hwb.aianswerer.ui.pages.extensions.LocalBankDetailPage
import com.hwb.aianswerer.ui.pages.extensions.McpServerDetailPage
import com.hwb.aianswerer.ui.pages.extensions.SearchProviderDetailPage
import com.hwb.aianswerer.ui.pages.models.ModelsTabPage
import com.hwb.aianswerer.ui.pages.models.ProviderDetailPage
import com.hwb.aianswerer.ui.theme.sandboxTheme
import com.hwb.aianswerer.ui.theme.*
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
    data class LocalBankDetail(val bankId: String) : MainSubpage
    data object BankImport : MainSubpage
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
    // 注意：这里不能对 focusGroup 调 requestFocus，否则焦点会落进组内第一个可获得焦点的
    // 子控件（配置页即输入框），导致一进详情页就弹出键盘。让焦点留在详情容器本身即可。
    Box(
        Modifier.fillMaxSize()
            .isolateTabPageWhenInactive(page == null)
            .semantics { paneTitle = title }
            .focusRequester(focusRequester)
            .focusable()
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
    private var pendingStealthProjectionCallback: ((Int, Intent?) -> Unit)? = null
    private var rootAuthJob: Job? = null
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
        if (AppConfig.getCaptureChannel() != CaptureChannel.STANDARD) return@registerForActivityResult
        if (result.resultCode == RESULT_OK) {
            screenCaptureResultCode = result.resultCode
            screenCaptureData = result.data
            if (checkOverlayPermission()) startAnswerMode()
            else requestOverlayPermission()
        } else {
            Toast.makeText(this, getString(R.string.toast_permission_capture_required), Toast.LENGTH_LONG).show()
        }
    }

    private val stealthProbeCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingStealthProjectionCallback
        pendingStealthProjectionCallback = null
        callback?.invoke(result.resultCode, result.data)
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
            if (screenCaptureResultCode != null && AppConfig.getCaptureChannel() == CaptureChannel.STANDARD) startAnswerMode()
            else proceedWithStartFlow()
        } else {
            Toast.makeText(this, getString(R.string.toast_permission_overlay_required), Toast.LENGTH_LONG).show()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restoreSystemBackProgress()
    }

    /**
     * Android 15+（SDK 35+）在部分定制系统（如 ColorOS）上预测性返回
     * [androidx.activity.BackEventCompat.progress] 恒为 0 的规避：
     *
     * Android 15（API 35）及以上的 ViewRootImpl.setView 会给 DecorView 窗口的 LayoutParams 副本加上
     * PRIVATE_FLAG_APP_PROGRESS_GENERATION_ALLOWED，system_server 据此认为应用会自己根据触摸算进度，
     * 让 Shell 不再下发进度；而在 ColorOS 等会拦截边缘手势触摸的 OEM 系统上，应用既收不到触摸也算不出进度，
     * 于是 onBackProgressed 持续收到 progress = 0。将 window.attributes 原样重设一次后，ViewRootImpl 会用
     * Window 自身属性覆盖副本并清除该内部标记，恢复由系统 Shell 下发进度（与 Android 14 行为一致）。
     * 注意该操作对所有 SDK >= 35 设备生效，会统一改为由系统 Shell 下发进度而非应用侧计算。
     *
     * 参考：suqi8/coui 的 PlatformBackProgress.android.kt、Hyoban《在 Compose 里复刻 Telegram 的返回和切换》。
     */
    private fun restoreSystemBackProgress() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        window.attributes = window.attributes
        AppLog.d("PredictiveBack", "已重设 window.attributes（SDK ${Build.VERSION.SDK_INT}），恢复系统下发返回进度")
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

            val subpageTransition = remember { SubpageTransitionState() }
            val tabsCovered by remember(subpageTransition) {
                derivedStateOf { activeSubpage != null || subpageTransition.progress > 0f }
            }
            val predictiveBackEnabled by remember {
                derivedStateOf {
                    // 仅订阅布尔结果变化，避免其他无关配置写入导致 MainActivity 顶层重组
                    ConfigRevision.current
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                        AppConfig.isPredictiveBackAnimationEnabled()
                }
            }
            // 兜底返回处理器（先入队，优先级低于下方预测性返回处理器与页内弹窗 BackHandler）：
            // 1. 当关闭「预测性返回动画」或设备为 API < 34 时，PredictiveBackAnimationHandler 处于禁用态，
            //    由此处负责直接关闭 activeSubpage（走普通 328ms 退场动画）；
            // 2. 二级页退场动画进行中（activeSubpage == null 但 tabsCovered == true）时吞掉返回键，
            //    避免退场中途误切底部标签或退出应用；
            // 3. 无二级页且不在首页时，按返回切回首页标签。
            BackHandler(enabled = tabsCovered || appTab != AppTab.HOME) {
                if (activeSubpage != null) activeSubpage = null
                else if (!tabsCovered) onAppTabSelected(AppTab.HOME)
            }
            // API 34+ 且开启「预测性返回动画」时，稳定挂载的 PredictiveBackAnimationHandler 接管二级页返回：
            // 系统手势进度实时驱动 SubpageTransitionState（详情页跟手右移、一级页视差复位），松手确认则关闭。
            // 处理器始终保持挂载（仅切换 enabled）且声明早于 SubpageTransitionHost，确保在 LIFO 栈中
            // 永远位于页内弹窗（如 ModelPickerDialog / ManualAddModelDialog）BackHandler 之前。
            val backAnimationScope = rememberCoroutineScope()
            PredictiveBackAnimationHandler(
                enabled = activeSubpage != null && predictiveBackEnabled,
                onStart = {
                    val started = subpageTransition.beginPredictiveBack()
                    if (started) {
                        backAnimationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            subpageTransition.holdPredictiveBack()
                        }
                    }
                    started
                },
                onProgress = { systemProgress ->
                    backAnimationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                        subpageTransition.dragPredictiveBack(systemProgress)
                    }
                },
                onCancel = {
                    val session = subpageTransition.cancelPredictiveBack()
                    if (activeSubpage != null && subpageTransition.targetOpen) {
                        backAnimationScope.launch(start = CoroutineStart.UNDISPATCHED) {
                            subpageTransition.snapBackFromCancel(session)
                        }
                    }
                },
                onInvoke = {
                    subpageTransition.cancelPredictiveBack()
                    activeSubpage = null
                }
            )
            // 提供静止目标暗色标志，避免主题渐变中点（lightMix 越过 0.5）触发整棵树重组
            CompositionLocalProvider(LocalIsDarkMode provides !restingT.isLight) {
                Box(Modifier.fillMaxSize()) {
                    SubpageTransitionHost(
                        state = subpageTransition,
                        open = activeSubpage != null,
                        backingColor = t.bg1,
                        detail = {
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
                                    is MainSubpage.LocalBankDetail -> LocalBankDetailPage(
                                        t = t,
                                        bankId = page.bankId,
                                        onBack = { activeSubpage = null }
                                    )
                                    is MainSubpage.BankImport -> BankImportPage(
                                        t = t,
                                        onBack = { activeSubpage = null },
                                        onOpenBankDetail = { id ->
                                            activeSubpage = MainSubpage.LocalBankDetail(id)
                                        }
                                    )
                                    null -> Unit
                                }
                            }
                        }
                    ) {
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
                                    modeSyncVersion = modeSyncVersion,
                                    onLeaveRootMode = ::cancelRootAuthorization,
                                    onRequestStealthMediaProjection = ::requestStealthProbeMediaProjection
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
                                    onOpenBankDetail = { id ->
                                        activeSubpage = MainSubpage.LocalBankDetail(id)
                                    },
                                    onOpenBankImport = {
                                        activeSubpage = MainSubpage.BankImport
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
        if (!LocalBankReadiness.canStartAnswerMode()) {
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

        val channel = AppConfig.getCaptureChannel()
        if (channel == CaptureChannel.ROOT) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                Toast.makeText(this, getString(R.string.root_requires_android_12), Toast.LENGTH_LONG).show()
                return
            }
            if (rootAuthJob?.isActive == true) {
                Toast.makeText(this, getString(R.string.root_auth_in_progress), Toast.LENGTH_SHORT).show()
                return
            }
            rootAuthJob = lifecycleScope.launch {
                try {
                    val granted = RootCaptureAccess.checkAccessCancellable {
                        !isFinishing && !isDestroyed && AppConfig.isRootCaptureModeEnabled()
                    }
                    if (isFinishing || isDestroyed || !AppConfig.isRootCaptureModeEnabled()) return@launch
                    if (granted) {
                        startAnswerMode(CaptureChannel.ROOT)
                    } else {
                        Toast.makeText(
                            this@MainActivity,
                            getString(R.string.root_auth_denied),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                } finally {
                    if (rootAuthJob === coroutineContext[Job]) rootAuthJob = null
                }
            }
            return
        }

        // Shizuku 模式：跳过 MediaProjection 录屏弹窗，校验 Shizuku 运行与授权后直接启动
        if (channel == CaptureChannel.SHIZUKU) {
            val status = ShizukuManager.refreshStatus(this)
            when (status) {
                ShizukuStatus.READY -> startAnswerMode(CaptureChannel.SHIZUKU)
                ShizukuStatus.PERMISSION_REQUIRED -> {
                    val requested = ShizukuManager.requestPermission(this) { granted ->
                        runOnUiThread {
                            if (isFinishing || isDestroyed || !AppConfig.isShizukuModeEnabled()) return@runOnUiThread
                            if (granted) {
                                startAnswerMode(CaptureChannel.SHIZUKU)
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
            startAnswerMode()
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

    /** 单次防截屏实测专用 MediaProjection 授权（Android 14+ 锁定整屏捕获，避免单应用模式漏测悬浮层）。 */
    private fun requestStealthProbeMediaProjection(onResult: (Int, Intent?) -> Unit) {
        pendingStealthProjectionCallback?.invoke(RESULT_CANCELED, null)
        pendingStealthProjectionCallback = onResult
        try {
            val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                projectionManager.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay()
                )
            } else {
                projectionManager.createScreenCaptureIntent()
            }
            stealthProbeCaptureLauncher.launch(intent)
        } catch (e: Exception) {
            AppLog.e("MainActivity", "Failed to launch stealth MediaProjection consent", e)
            pendingStealthProjectionCallback = null
            onResult(RESULT_CANCELED, null)
        }
    }

    override fun onDestroy() {
        pendingStealthProjectionCallback = null
        super.onDestroy()
    }

    private fun startAnswerMode(channel: CaptureChannel = CaptureChannel.STANDARD) {
        if (channel != AppConfig.getCaptureChannel()) return
        if (channel == CaptureChannel.ROOT && !RootCaptureAccess.isAuthorized) return
        if (channel == CaptureChannel.STANDARD && AppConfig.isAccessibilityCaptureMode() && !ScreenReaderService.isActive) {
            Toast.makeText(this, getString(R.string.accessibility_service_not_enabled), Toast.LENGTH_LONG).show()
            return
        }
        // Re-read settings in case user changed them on HomePage
        selectedQuestionTypes = AppConfig.getQuestionTypes()
        cropMode = AppConfig.getCropMode()
        val intent = Intent(this, FloatingWindowService::class.java).apply {
            if (channel == CaptureChannel.STANDARD) {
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
            if (channel == CaptureChannel.ROOT) RootCaptureAccess.invalidate()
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

    private fun cancelRootAuthorization() {
        rootAuthJob?.cancel()
        rootAuthJob = null
        RootCaptureAccess.invalidate()
    }

    private fun stopAnswerMode() {
        cancelRootAuthorization()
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
