package com.hwb.aianswerer.ui.pages.extensions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.mcp.McpTransport
import com.hwb.aianswerer.ui.components.SegmentOption
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19SegmentedBar
import com.hwb.aianswerer.ui.components.IosBottomSheet
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

@Composable
internal fun ExtensionSubpageTopHeader(
    title: String,
    checked: Boolean,
    t: Th,
    onBack: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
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
            text = title,
            style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 15.5.sp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
        )
        V19Switch(checked = checked, t = t, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun AddMcpServerSheet(
    t: Th,
    onDismiss: () -> Unit,
    onSave: (name: String, transport: McpTransport, endpoint: String, token: String) -> (() -> Unit)?
) {
    var name by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf(McpTransport.STREAMABLE_HTTP) }
    var endpoint by remember { mutableStateOf("http://127.0.0.1:3005/mcp") }
    var token by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    IosBottomSheet(
        title = "添加自定义 MCP Server",
        t = t,
        onDismiss = onDismiss
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it; errorText = null },
            label = { Text("服务名称") },
            placeholder = { Text("如：本地题库 MCP") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        V19SegmentedBar(
            options = McpTransport.entries.map { SegmentOption(it, it.displayName) },
            selected = transport,
            compact = true,
            t = t,
            onSelect = { transport = it }
        )
        OutlinedTextField(
            value = endpoint,
            onValueChange = { endpoint = it; errorText = null },
            label = { Text("Endpoint URL") },
            placeholder = { Text("https://.../mcp 或 http://127.0.0.1:3001/sse") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("鉴权 Token（可选，将加密存储）") },
            placeholder = { Text("Bearer ...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        errorText?.let { err ->
            Text(err, style = DW.BodySmall.copy(color = t.err))
        }
        Spacer(Modifier.height(4.dp))
        V19ActionButton(
            text = "保存配置并进入详情",
            t = t,
            primary = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                val trimmedEndpoint = endpoint.trim()
                if (!trimmedEndpoint.startsWith("http://") && !trimmedEndpoint.startsWith("https://")) {
                    errorText = "Endpoint 必须以 http:// 或 https:// 开头"
                    return@V19ActionButton
                }
                val finalName = name.trim().ifBlank { "自定义 MCP" }
                val afterClose = onSave(finalName, transport, trimmedEndpoint, token.trim())
                if (afterClose != null) {
                    requestDismiss(onClosed = afterClose)
                }
            }
        )
    }
}
