package com.hwb.aianswerer.ui.pages.models

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.api.vision.OpenAIVisionConfig
import com.hwb.aianswerer.api.vision.OpenAIVisionProvider
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.providers.DynamicApiClient
import com.hwb.aianswerer.providers.ProviderStorage
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.pages.TestState
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import kotlinx.coroutines.launch

/**
 * 厂商详情全屏二级子页（从「模型」Tab 滑入覆盖底栏）：
 * - 接口连接配置（Base URL、加密 API Key 草稿保存、官网/Key 链接、拉取远端模型、连接测速）
 * - 模型列表与高级单模型编辑器，内置一键「主」(LLM) / 「视」(VLM) 槽位直派（同时落盘 providerId）
 */
@Composable
fun ProviderDetailPage(
    t: Th,
    providerId: String,
    onBack: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var provider by remember(providerId) {
        val loaded = if (isPreview) {
            previewProviderStates().firstOrNull { it.def.id == providerId } ?: previewProviderStates().first()
        } else {
            buildInitialProviders().firstOrNull { it.def.id == providerId }
        }
        mutableStateOf(loaded)
    }

    val current = provider
    if (current == null) {
        LaunchedEffect(providerId) { onBack() }
        return
    }

    var testState by remember(providerId) { mutableStateOf<TestState?>(null) }
    var testModelLabel by remember(providerId) { mutableStateOf("") }
    var llmConcurrencyState by remember(providerId) { mutableStateOf<TestState?>(null) }
    var llmConcurrencyLabel by remember(providerId) { mutableStateOf("") }
    var vlmConcurrencyState by remember(providerId) { mutableStateOf<TestState?>(null) }
    var vlmConcurrencyLabel by remember(providerId) { mutableStateOf("") }
    var editingModelId by remember(providerId) { mutableStateOf<String?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    var showManualAdd by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var hasUnsavedDraft by remember(providerId) { mutableStateOf(false) }

    var activeLlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getModelName()) }
    var activeLlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getLlmProviderId()) }
    var activeVlmModel by remember { mutableStateOf(if (isPreview) "deepseek-flash" else AppConfig.getVisionModelName()) }
    var activeVlmProviderId by remember { mutableStateOf(if (isPreview) "deepseek" else AppConfig.getVlmProviderId()) }
    var visionEnabled by remember { mutableStateOf(if (isPreview) true else AppConfig.isVisionEnabled()) }
    val concurrencyLimit = remember(isPreview) {
        if (isPreview) 10 else AppConfig.getMaxConcurrency().coerceIn(1, DynamicApiClient.MAX_CONCURRENCY_TEST_REQUESTS)
    }

    BackHandler(enabled = showModelPicker || showManualAdd || showDeleteConfirm) {
        showModelPicker = false
        showManualAdd = false
        showDeleteConfirm = false
    }

    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bgBrush = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset.Zero,
        end = Offset(1200f, 2400f)
    )

    fun saveNow(next: ProviderState, toastText: String? = null) {
        provider = next
        if (!isPreview) persistProviderState(next)
        hasUnsavedDraft = false
        if (toastText != null) Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
    }

    Box(Modifier.fillMaxSize().background(bgBrush)) {
        Column(Modifier.fillMaxSize()) {
            // ── Subpage Header ──
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = statusTop + 8.dp, start = 16.dp, end = 16.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(t.subtleSurface())
                        .border(1.dp, t.hairlineBorder(), RoundedCornerShape(10.dp))
                        .clickable(onClick = onBack)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(LocalIcons.ArrowBack, contentDescription = "返回", tint = t.ob, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("返回", style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold))
                }
                Text(
                    text = current.def.name,
                    style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
                )
                V19Switch(
                    checked = current.enabled,
                    t = t,
                    onCheckedChange = { enable -> saveNow(current.copy(enabled = enable)) }
                )
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .padding(bottom = 28.dp + navBottom),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── Card 1: Connection Config ──
                V19Card(t = t) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("接口连接配置", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (hasUnsavedDraft) V19MicroBadge("未保存", t, tone = BadgeTone.WARN)
                            val lat = (testState as? TestState.Success)?.ms
                            V19MicroBadge(
                                text = if (lat != null) "${lat}ms" else current.def.type.label,
                                t = t,
                                tone = if (lat != null) BadgeTone.OK else BadgeTone.NEUTRAL,
                                mono = lat != null
                            )
                        }
                    }

                    ModelConfigField(
                        t = t,
                        label = "Base URL",
                        hint = current.def.apiHost.ifBlank { "https://api.example.com/v1" },
                        value = current.customHost.ifBlank { current.def.apiHost },
                        onValueChange = { v ->
                            provider = current.copy(customHost = v)
                            hasUnsavedDraft = true
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    ModelConfigField(
                        t = t,
                        label = "API Key",
                        hint = if (current.def.type == ModelProviderType.OLLAMA) "本地 Ollama 通常无需填写" else "输入 API Key...",
                        value = current.apiKey,
                        onValueChange = { v ->
                            provider = current.copy(apiKey = v)
                            hasUnsavedDraft = true
                        },
                        isPassword = true
                    )

                    if (current.def.officialUrl != null || current.def.apiKeyUrl != null) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            current.def.officialUrl?.let { ModelLinkButton(t, "官方网站", it) }
                            current.def.apiKeyUrl?.let { ModelLinkButton(t, "获取 API Key", it) }
                        }
                    }

                    val typeStr = when (current.def.type) {
                        ModelProviderType.ANTHROPIC -> "anthropic"
                        ModelProviderType.OLLAMA -> "ollama"
                        else -> "openai"
                    }
                    val llmTestTarget = current.selectedModels.firstOrNull {
                        it == activeLlmModel && (activeLlmProviderId.isBlank() || activeLlmProviderId == current.def.id)
                    } ?: current.selectedModels.firstOrNull()
                    val visionModels = current.selectedModels.filter { mid ->
                        val cfg = current.modelConfigs[mid]
                        cfg?.inputModalities?.takeIf { it.isNotEmpty() }
                            ?.any { it.equals("image", ignoreCase = true) }
                            ?: ModelCapabilityChecker.isVisionModel(mid)
                    }
                    val vlmTestTarget = visionModels.firstOrNull {
                        it == activeVlmModel && (activeVlmProviderId.isBlank() || activeVlmProviderId == current.def.id)
                    } ?: visionModels.firstOrNull()
                    val supportsVlmConcurrency = vlmTestTarget != null && current.def.type != ModelProviderType.ANTHROPIC

                    Spacer(Modifier.height(12.dp))
                    V19EqualHeightRow {
                        V19ActionButton(
                            text = "↻ 选择 / 拉取模型",
                            t = t,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = { showModelPicker = true }
                        )
                        V19ActionButton(
                            text = if (testState is TestState.Testing) "测速中..." else "测试连接",
                            t = t,
                            enabled = testState !is TestState.Testing,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                if (isPreview) return@V19ActionButton
                                val host = current.customHost.ifBlank { current.def.apiHost }
                                val key = current.apiKey
                                val isOllama = current.def.type == ModelProviderType.OLLAMA
                                if (host.isBlank() || (!isOllama && key.isBlank())) {
                                    testState = TestState.Error("请先填写 Base URL 和 API Key")
                                    return@V19ActionButton
                                }
                                if (llmTestTarget.isNullOrBlank()) {
                                    testState = TestState.Error("请先添加至少一个模型再测速")
                                    return@V19ActionButton
                                }
                                testModelLabel = llmTestTarget
                                testState = TestState.Testing
                                scope.launch {
                                    val res = DynamicApiClient.testConnection(host, key, llmTestTarget, typeStr)
                                    testState = if (res.isSuccess) TestState.Success(res.getOrNull() ?: 0L)
                                    else TestState.Error(res.exceptionOrNull()?.message ?: "连接失败")
                                }
                            }
                        )
                    }

                    Spacer(Modifier.height(8.dp))
                    V19EqualHeightRow {
                        V19ActionButton(
                            text = when {
                                llmConcurrencyState is TestState.Testing -> "并发测速中..."
                                supportsVlmConcurrency -> "LLM 并发 ($concurrencyLimit)"
                                else -> "并发测试 ($concurrencyLimit 并发)"
                            },
                            t = t,
                            enabled = llmConcurrencyState !is TestState.Testing,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = {
                                if (isPreview) return@V19ActionButton
                                val host = current.customHost.ifBlank { current.def.apiHost }
                                val key = current.apiKey
                                val isOllama = current.def.type == ModelProviderType.OLLAMA
                                if (host.isBlank() || (!isOllama && key.isBlank())) {
                                    llmConcurrencyState = TestState.Error("请先填写 Base URL 和 API Key")
                                    return@V19ActionButton
                                }
                                if (llmTestTarget.isNullOrBlank()) {
                                    llmConcurrencyState = TestState.Error("请先添加至少一个模型再测试并发")
                                    return@V19ActionButton
                                }
                                llmConcurrencyLabel = llmTestTarget
                                llmConcurrencyState = TestState.Testing
                                scope.launch {
                                    val res = DynamicApiClient.testConcurrency(
                                        apiHost = host,
                                        apiKey = key,
                                        modelName = llmTestTarget,
                                        type = typeStr,
                                        concurrency = concurrencyLimit
                                    )
                                    llmConcurrencyState = if (res.isSuccess) TestState.Success(res.getOrNull() ?: 0L)
                                    else TestState.Error(res.exceptionOrNull()?.message ?: "并发测试失败")
                                }
                            }
                        )
                        if (supportsVlmConcurrency) {
                            val targetVlm = vlmTestTarget!!
                            V19ActionButton(
                                text = if (vlmConcurrencyState is TestState.Testing) "视觉压测中..." else "VLM 并发 ($concurrencyLimit)",
                                t = t,
                                enabled = vlmConcurrencyState !is TestState.Testing,
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                onClick = {
                                    if (isPreview) return@V19ActionButton
                                    val host = current.customHost.ifBlank { current.def.apiHost }
                                    val key = current.apiKey
                                    val isOllama = current.def.type == ModelProviderType.OLLAMA
                                    if (host.isBlank() || (!isOllama && key.isBlank())) {
                                        vlmConcurrencyState = TestState.Error("请先填写 Base URL 和 API Key")
                                        return@V19ActionButton
                                    }
                                    vlmConcurrencyLabel = targetVlm
                                    vlmConcurrencyState = TestState.Testing
                                    scope.launch {
                                        val vlmConfig = OpenAIVisionConfig(
                                            baseUrl = DynamicApiClient.buildChatEndpointUrl(host, typeStr),
                                            apiKey = key,
                                            modelName = targetVlm,
                                            temperature = AppConfig.getVisionTemperature(),
                                            maxTokens = AppConfig.getVisionMaxTokens(),
                                            useJsonMode = AppConfig.getVisionJsonMode()
                                        )
                                        val res = OpenAIVisionProvider.testConcurrency(
                                            config = vlmConfig,
                                            concurrency = concurrencyLimit,
                                            allowEmptyKey = isOllama
                                        )
                                        vlmConcurrencyState = if (res.isSuccess) TestState.Success(res.getOrNull() ?: 0L)
                                        else TestState.Error(res.exceptionOrNull()?.message ?: "视觉并发测试失败")
                                    }
                                }
                            )
                        }
                    }

                    when (val ts = testState) {
                        is TestState.Success -> {
                            Spacer(Modifier.height(6.dp))
                            val targetSuffix = if (testModelLabel.isNotBlank()) " · $testModelLabel" else ""
                            Text("✓ 连接成功$targetSuffix (${ts.ms}ms)", style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp))
                        }
                        is TestState.Error -> {
                            Spacer(Modifier.height(6.dp))
                            Text("✕ 连接失败：${ts.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                        }
                        else -> Unit
                    }

                    when (val cs = llmConcurrencyState) {
                        is TestState.Success -> {
                            Spacer(Modifier.height(4.dp))
                            val targetSuffix = if (llmConcurrencyLabel.isNotBlank()) " · $llmConcurrencyLabel" else ""
                            Text(
                                "✓ LLM 并发 ($concurrencyLimit)$targetSuffix 通过 (${cs.ms}ms)",
                                style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp)
                            )
                        }
                        is TestState.Error -> {
                            Spacer(Modifier.height(4.dp))
                            Text("✕ LLM 并发失败：${cs.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                        }
                        else -> Unit
                    }

                    when (val vcs = vlmConcurrencyState) {
                        is TestState.Success -> {
                            Spacer(Modifier.height(4.dp))
                            val targetSuffix = if (vlmConcurrencyLabel.isNotBlank()) " · $vlmConcurrencyLabel" else ""
                            Text(
                                "✓ VLM 并发 ($concurrencyLimit)$targetSuffix 通过 (${vcs.ms}ms)",
                                style = DW.LabelSmall.copy(color = t.ok, fontSize = 11.5.sp)
                            )
                        }
                        is TestState.Error -> {
                            Spacer(Modifier.height(4.dp))
                            Text("✕ VLM 并发失败：${vcs.msg}", style = DW.LabelSmall.copy(color = t.err, fontSize = 11.5.sp))
                        }
                        else -> Unit
                    }

                    Spacer(Modifier.height(10.dp))
                    V19EqualHeightRow {
                        V19ActionButton(
                            text = if (hasUnsavedDraft) "保存配置 *" else "保存配置",
                            t = t,
                            primary = true,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            onClick = { saveNow(current, "${current.def.name} 配置已保存") }
                        )
                        if (current.isUserCustomProvider) {
                            V19ActionButton(
                                text = "删除厂商",
                                t = t,
                                danger = true,
                                modifier = Modifier.fillMaxHeight(),
                                onClick = { showDeleteConfirm = true }
                            )
                        }
                    }
                }

                // ── Card 2: Selected Models + Slot Assignment (主 / 视) + Per-Model Editor ──
                V19Card(t = t) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "模型列表 (${current.selectedModels.size})",
                            style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        )
                        Text(
                            "+ 手动添加模型",
                            style = DW.LabelMedium.copy(color = t.p, fontWeight = FontWeight.SemiBold, fontSize = 12.sp),
                            modifier = Modifier.clickable { showManualAdd = true }
                        )
                    }

                    if (current.selectedModels.isEmpty()) {
                        Text(
                            "尚未为该厂商选择模型。点击上方「选择 / 拉取模型」或「+ 手动添加模型」加入后，可直接点击「主 / 视」一键指派。",
                            style = DW.BodySmall.copy(color = t.osv, fontSize = 12.sp, lineHeight = 18.sp)
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val idSet = current.selectedModels.toSet()
                            current.selectedModels.forEach { mid ->
                                val isLlm = mid == activeLlmModel &&
                                    (activeLlmProviderId.isBlank() || activeLlmProviderId == current.def.id)
                                val isVlm = visionEnabled && mid == activeVlmModel &&
                                    (activeVlmProviderId.isBlank() || activeVlmProviderId == current.def.id)

                                EditableModelRow(
                                    t = t,
                                    modelId = mid,
                                    existingModelIds = idSet,
                                    config = current.modelConfigs[mid],
                                    expanded = editingModelId == mid,
                                    isActiveLlm = isLlm,
                                    isActiveVlm = isVlm,
                                    onToggleExpand = { editingModelId = if (editingModelId == mid) null else mid },
                                    onAssignLlm = {
                                        val enabledState = if (!current.enabled) current.copy(enabled = true) else current
                                        saveNow(enabledState)
                                        activeLlmModel = mid
                                        activeLlmProviderId = current.def.id
                                        if (!isPreview) {
                                            AppConfig.saveModelName(mid)
                                            AppConfig.saveLlmProviderId(current.def.id)
                                        }
                                        Toast.makeText(context, "已将 ${current.def.name} / $mid 设为主推理模型 (LLM)", Toast.LENGTH_SHORT).show()
                                    },
                                    onAssignVlm = {
                                        if (isVlm) {
                                            visionEnabled = false
                                            if (!isPreview) AppConfig.saveVisionEnabled(false)
                                            Toast.makeText(context, "已关闭视觉模型 (VLM)", Toast.LENGTH_SHORT).show()
                                        } else {
                                            val enabledState = if (!current.enabled) current.copy(enabled = true) else current
                                            saveNow(enabledState)
                                            activeVlmModel = mid
                                            activeVlmProviderId = current.def.id
                                            visionEnabled = true
                                            if (!isPreview) {
                                                AppConfig.saveVisionModelName(mid)
                                                AppConfig.saveVlmProviderId(current.def.id)
                                                AppConfig.saveVisionEnabled(true)
                                            }
                                            Toast.makeText(context, "已将 ${current.def.name} / $mid 设为视觉模型 (VLM)", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onUpdateModel = { oldId, updatedCfg ->
                                        val newId = updatedCfg.id.trim().ifEmpty { oldId }
                                        if (newId != oldId && newId in current.selectedModels) return@EditableModelRow
                                        val newSelected = current.selectedModels.map { if (it == oldId) newId else it }
                                        val newConfigs = current.modelConfigs.toMutableMap().apply {
                                            remove(oldId)
                                            put(newId, updatedCfg.copy(id = newId))
                                        }
                                        val newAvailable = if (newId != oldId) {
                                            (current.def.availableModels.map { if (it == oldId) newId else it } + newId).distinct()
                                        } else current.def.availableModels
                                        saveNow(
                                            current.copy(
                                                selectedModels = newSelected,
                                                modelConfigs = newConfigs,
                                                def = current.def.copy(availableModels = newAvailable)
                                            )
                                        )
                                        if (newId != oldId) {
                                            if (editingModelId == oldId) editingModelId = newId
                                            if (!isPreview) {
                                                if (AppConfig.getModelName() == oldId) {
                                                    AppConfig.saveModelName(newId)
                                                    activeLlmModel = newId
                                                }
                                                if (AppConfig.getVisionModelName() == oldId) {
                                                    AppConfig.saveVisionModelName(newId)
                                                    activeVlmModel = newId
                                                }
                                            }
                                        }
                                    },
                                    onResetConfig = { targetId ->
                                        saveNow(current.copy(modelConfigs = current.modelConfigs - targetId))
                                    },
                                    onRemove = {
                                        if (editingModelId == mid) editingModelId = null
                                        saveNow(
                                            current.copy(
                                                selectedModels = current.selectedModels - mid,
                                                modelConfigs = current.modelConfigs - mid
                                            )
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── Dialog Overlays ──
        if (showModelPicker) {
            val typeStr = when (current.def.type) {
                ModelProviderType.ANTHROPIC -> "anthropic"
                ModelProviderType.OLLAMA -> "ollama"
                else -> "openai"
            }
            ModelPickerDialog(
                t = t,
                providerName = current.def.name,
                providerType = typeStr,
                apiHost = current.customHost.ifBlank { current.def.apiHost },
                apiKey = current.apiKey,
                availableModels = current.def.availableModels,
                initiallySelected = current.selectedModels.toSet(),
                onDismiss = { showModelPicker = false },
                onConfirm = { selected, fetched ->
                    val mergedAvail = (fetched + current.def.availableModels + selected).distinct()
                    val keptConfigs = current.modelConfigs.filterKeys { it in selected }
                    saveNow(
                        current.copy(
                            selectedModels = selected,
                            modelConfigs = keptConfigs,
                            def = current.def.copy(availableModels = mergedAvail)
                        ),
                        "已更新 ${selected.size} 个模型"
                    )
                    showModelPicker = false
                }
            )
        }

        if (showManualAdd) {
            ManualAddModelDialog(
                t = t,
                providerName = current.def.name,
                onDismiss = { showManualAdd = false },
                onAdd = { customCfg ->
                    val newSelected = (current.selectedModels + customCfg.id).distinct()
                    val newAvail = (current.def.availableModels + customCfg.id).distinct()
                    saveNow(
                        current.copy(
                            selectedModels = newSelected,
                            modelConfigs = current.modelConfigs + (customCfg.id to customCfg),
                            def = current.def.copy(availableModels = newAvail)
                        ),
                        "已添加模型 ${customCfg.id}"
                    )
                    showManualAdd = false
                }
            )
        }

        if (showDeleteConfirm) {
            PremiumDialog(
                onDismiss = { showDeleteConfirm = false },
                title = "删除自定义厂商",
                message = "确定要删除「${current.def.name}」及其 API Key 和自定义模型配置吗？",
                confirmText = "删除",
                onConfirm = {
                    if (!isPreview) ProviderStorage.deleteUserConfig(current.def.id)
                    showDeleteConfirm = false
                    onBack()
                },
                dismissText = "取消",
                onDismissAction = { showDeleteConfirm = false }
            )
        }
    }
}
