package com.hwb.aianswerer.api.diagnostics

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.hwb.aianswerer.bank.BankRepository
import com.hwb.aianswerer.bank.rag.LocalBankRagEngine
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.config.BankConfig
import com.hwb.aianswerer.mcp.McpRegistry
import com.hwb.aianswerer.mcp.McpServerStorage
import com.hwb.aianswerer.providers.WebSearchStorage

/**
 * 配置快照采集器：唯一负责从持久化单例读取当前配置，避免各检测器直接耦合全局存储。
 */
internal object AvailabilitySnapshotCollector {

    fun collect(
        missingPermissionTitles: List<String> = emptyList(),
        readyPermissionCount: Int = 0,
        totalPermissionCount: Int = 0,
        overlayGranted: Boolean = true,
        sdkInt: Int = Build.VERSION.SDK_INT,
        currentOsFingerprint: String = Build.VERSION.INCREMENTAL.orEmpty()
    ): AvailabilitySnapshot {
        val enabledSearch = runCatching { WebSearchStorage.getEnabledProviders() }
            .getOrDefault(emptyList())
        val enabledMcp = runCatching { McpServerStorage.getEnabledServers() }
            .getOrDefault(emptyList())
        val bankMode = BankConfig.getMode()
        val enabledBanks = runCatching {
            BankRepository.getInstance().listBanks().filter { it.enabled && it.questionCount > 0 }
        }.getOrDefault(emptyList())
        val bankRagEnabled = BankConfig.isRagEnabled()
        val bankRagTarget = if (bankRagEnabled) {
            runCatching { LocalBankRagEngine.resolveConfiguredRoute() }.getOrNull()
        } else null
        return AvailabilitySnapshot(
            missingPermissionTitles = missingPermissionTitles,
            readyPermissionCount = readyPermissionCount,
            totalPermissionCount = totalPermissionCount,
            llmTarget = AppConfig.resolveLlmRoute(),
            visionRequested = AppConfig.isVisionRequested(),
            vlmTarget = AppConfig.resolveVlmRoute(),
            visionJsonMode = AppConfig.getVisionJsonMode(),
            outputLanguage = AppConfig.getOutputLanguage(),
            searchGlobalEnabled = WebSearchStorage.isSearchEnabled(),
            selectedSearchName = AppConfig.getWebSearchProvider(),
            enabledSearchProviders = enabledSearch,
            enabledMcpServers = enabledMcp,
            mcpClientReady = McpRegistry.isClientReady(),
            bankMode = bankMode,
            enabledBankCount = enabledBanks.size,
            enabledBankQuestionCount = enabledBanks.sumOf { it.questionCount },
            bankRagEnabled = bankRagEnabled,
            bankRagTarget = bankRagTarget,
            stealthModeEnabled = runCatching { AppConfig.isStealthModeEnabled() }.getOrDefault(false),
            sdkInt = sdkInt,
            overlayGranted = overlayGranted,
            currentOsFingerprint = currentOsFingerprint,
            stealthSelfTestCache = runCatching { AppConfig.getStealthSelfTestCache() }.getOrNull(),
            audioAsrEnabled = runCatching { AppConfig.isAudioAsrEnabled() }.getOrDefault(false),
            audioRecordPermissionGranted = runCatching {
                ContextCompat.checkSelfPermission(
                    MyApplication.getAppContext(),
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false),
            asrEngineMode = runCatching { AppConfig.getAsrEngineMode() }
                .getOrDefault(com.hwb.aianswerer.models.AsrEngineMode.CLOUD_OPENAI),
            asrEndpoint = runCatching { AppConfig.getAsrEndpoint() }.getOrDefault(""),
            asrApiKey = runCatching { AppConfig.getAsrApiKey() }.getOrDefault(""),
            asrModelId = runCatching { AppConfig.getAsrModelId() }.getOrDefault("")
        )
    }
}
