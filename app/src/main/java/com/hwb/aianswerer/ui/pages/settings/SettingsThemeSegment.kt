package com.hwb.aianswerer.ui.pages.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.MyApplication
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.V19EqualHeightRow
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.solidCardSurface
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.navigation.LocalTabPageActive
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.ThemeManager
import com.hwb.aianswerer.ui.theme.ThemePresets
import com.hwb.aianswerer.ui.theme.ThemeState
import com.hwb.aianswerer.utils.ClipboardUtil

@Composable
internal fun SettingsThemeSegment(
    t: Th,
    pageActive: Boolean,
    onToast: (String) -> Unit
) {
    val isPreview = LocalInspectionMode.current
    var showImportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(pageActive) {
        if (!pageActive) showImportDialog = false
    }

    val currentPresetId = if (isPreview) ThemePresets.DEEP_CREAM else ThemeManager.currentPresetId
    val darkMode = if (isPreview) 1 else ThemeState.darkMode
    val builtInEntries = remember { ThemePresets.BUILT_IN.entries.toList() }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        V19Card(t = t, modifier = Modifier.tabEntrance(2)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("内置主题配色 (${builtInEntries.size} 套)", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
                V19MicroBadge("长按可导出 JSON", t)
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                builtInEntries.chunked(2).forEach { pair ->
                    V19EqualHeightRow {
                        pair.forEach { (id, triple) ->
                            val (displayName, lightTh, darkTh) = triple
                            ThemeSwatchTile(
                                id = id,
                                name = displayName,
                                previewTh = if (t.isLight) lightTh else darkTh,
                                selected = id == currentPresetId,
                                t = t,
                                onSelect = { if (!isPreview) ThemeManager.selectPreset(id) },
                                onExport = {
                                    if (!isPreview) {
                                        val json = ThemeManager.exportTheme(id)
                                        if (json != null) {
                                            ClipboardUtil.copyToClipboard(MyApplication.getAppContext(), json)
                                            onToast("已复制「$displayName」JSON 到剪贴板")
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Text("深浅色外观", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 6.dp))
            V19SegmentedBar(
                options = listOf(
                    SegmentOption(0, "跟随系统"),
                    SegmentOption(1, "亮色"),
                    SegmentOption(2, "暗色")
                ),
                selected = darkMode,
                t = t,
                onSelect = { mode ->
                    if (!isPreview) ThemeState.update(mode)
                }
            )
        }

        V19Card(t = t, modifier = Modifier.tabEntrance(3)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                    Text("自定义主题 JSON", style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold, fontSize = 13.sp))
                    Text("支持导入或管理社区配色包", style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
                }
                V19ActionButton(
                    text = "+ 导入 JSON",
                    t = t,
                    primary = true,
                    onClick = { showImportDialog = true }
                )
            }

            val customList = if (isPreview) emptyList() else ThemeManager.customThemes.values.toList()
            if (customList.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    customList.forEach { def ->
                        val selected = currentPresetId == def.id
                        val dotColor = Color(def.light.primary.toULong().toInt())
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) t.pc else t.subtleSurface())
                                .border(1.dp, if (selected) t.p else t.hairlineBorder(), RoundedCornerShape(12.dp))
                                .clickable { ThemeManager.selectPreset(def.id) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                V19StatusDot(dotColor, size = 10.dp)
                                Text(
                                    def.name,
                                    style = DW.BodySmall.copy(
                                        color = if (selected) t.opc else t.ob,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                V19ActionButton(
                                    text = "导出",
                                    t = t,
                                    onClick = {
                                        val json = ThemeManager.exportTheme(def.id)
                                        if (json != null) {
                                            ClipboardUtil.copyToClipboard(MyApplication.getAppContext(), json)
                                            onToast("已导出「${def.name}」JSON")
                                        }
                                    }
                                )
                                V19ActionButton(
                                    text = "删除",
                                    t = t,
                                    danger = true,
                                    onClick = {
                                        ThemeManager.removeCustomTheme(def.id)
                                        onToast("已删除「${def.name}」")
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showImportDialog) {
        CustomThemeImportDialog(
            t = t,
            onDismiss = { showImportDialog = false },
            onImported = { msg ->
                showImportDialog = false
                onToast(msg)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ThemeSwatchTile(
    id: String,
    name: String,
    previewTh: Th,
    selected: Boolean,
    t: Th,
    onSelect: () -> Unit,
    onExport: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menuOpen by remember { mutableStateOf(false) }
    val pageActive = LocalTabPageActive.current
    LaunchedEffect(pageActive) { if (!pageActive) menuOpen = false }

    val shape = RoundedCornerShape(15.dp)
    Box(modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .clip(shape)
                .background(t.solidCardSurface())
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) t.p else t.hairlineBorder(),
                    shape = shape
                )
                .combinedClickable(onClick = onSelect, onLongClick = { menuOpen = true })
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(previewTh.bg1, previewTh.bg3)))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    id,
                    style = DW.LabelSmall.copy(
                        color = previewTh.ob.copy(alpha = 0.72f),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.5.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 4.dp)
                )
                Box(
                    Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(previewTh.p)
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    name,
                    style = DW.LabelMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 11.5.sp),
                    maxLines = 1
                )
                if (selected) {
                    Text("✓", style = DW.LabelSmall.copy(color = t.p, fontWeight = FontWeight.Bold))
                }
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("导出 JSON 到剪贴板") },
                onClick = { menuOpen = false; onExport() }
            )
        }
    }
}

@Composable
private fun CustomThemeImportDialog(
    t: Th,
    onDismiss: () -> Unit,
    onImported: (String) -> Unit
) {
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入自定义主题 JSON", style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("粘贴自定义主题 JSON（支持 // 与 /* */ 注释）", style = DW.BodySmall.copy(color = t.osv))
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it; importError = null },
                    placeholder = { Text("{\"id\":\"my_theme\",\"name\":\"我的主题\",...}") },
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                importError?.let { err ->
                    Text(err, style = DW.BodySmall.copy(color = t.err))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when (val res = ThemeManager.importCustomTheme(importText)) {
                    is ThemeManager.ImportResult.Success -> {
                        ThemeManager.selectPreset(res.themeId)
                        onImported("已导入并应用自定义主题")
                    }
                    is ThemeManager.ImportResult.Error -> {
                        importError = res.message
                    }
                }
            }) {
                Text("导入", color = t.p, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = t.osv) }
        }
    )
}
