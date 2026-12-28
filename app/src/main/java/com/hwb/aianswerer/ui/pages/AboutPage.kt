package com.hwb.aianswerer.ui.pages

import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.ui.components.V19Card
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.subtleSurface
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DH
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed
import com.hwb.aianswerer.ui.theme.contrastOnColor

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "关于子页 — Light")
@Composable private fun AboutLightPreview() { Themed(LH) { AboutPage(it, onBack = {}) } }

@Preview(showSystemUi = true, showBackground = true, name = "关于子页 — Dark")
@Composable private fun AboutDarkPreview() { Themed(DH) { AboutPage(it, onBack = {}) } }

// =============================================================================
// About Subpage (Opened from Settings Top-Right Info Button)
// =============================================================================
@Composable
fun AboutPage(
    t: Th,
    bottomInset: Dp = 0.dp,
    onBack: (() -> Unit)? = null
) {
    val scrollState = rememberScrollState()
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bgBrush = Brush.linearGradient(
        listOf(t.bg1, t.bg2, t.bg3, t.bg4, t.bg5),
        start = Offset.Zero,
        end = Offset(1200f, 2400f)
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(bgBrush)
    ) {
        // Subpage Top Bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = statusTop + 8.dp, start = 16.dp, end = 16.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (onBack != null) {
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
            } else {
                Spacer(Modifier.width(56.dp))
            }
            Text("关于 FloatyAnswer", style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 16.sp))
            Spacer(Modifier.width(56.dp))
        }

        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .padding(bottom = 24.dp + navBottom + bottomInset),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            V19Card(t = t, contentPadding = 20.dp) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(62.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Brush.linearGradient(listOf(t.p, t.pe))),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "AI",
                            style = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, color = t.p.contrastOnColor())
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text("FloatyAnswer", style = DW.TitleLarge.copy(color = t.ob, fontWeight = FontWeight.Bold))
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Kotlin 2.1.20 · AGPL-3.0",
                        style = DW.LabelSmall.copy(color = t.osv, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "安卓悬浮窗截图识题与学习助手，支持本地 OCR、Shizuku 静默读屏、VLM 同模型直答、联网搜索与通用 MCP 扩展接口。",
                        style = DW.BodySmall.copy(color = t.osv, lineHeight = 20.sp)
                    )
                }
            }

            V19Card(t = t) {
                Text("核心技术与架构", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp), modifier = Modifier.padding(bottom = 6.dp))
                AboutRow(t, "UI 框架", "Jetpack Compose + Material3")
                Sep(t)
                AboutRow(t, "玻璃渲染", "AndroidLiquidGlass (AGSL)")
                Sep(t)
                AboutRow(t, "静默通道", "Shizuku AIDL + UiAutomation")
                Sep(t)
                AboutRow(t, "网络与存储", "OkHttp 4.12 · MMKV · Security-Crypto")
                Sep(t)
                AboutRow(t, "本地识别", "MLKit Text Recognition")
                Sep(t)
                AboutRow(t, "最低支持", "Android 10 (API 29)")
            }

            V19Card(t = t) {
                val ctx = LocalContext.current
                Text("开源地址", style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp), modifier = Modifier.padding(bottom = 8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(t.p.copy(alpha = if (t.isLight) 0.08f else 0.14f))
                        .clickable {
                            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Townrain/FloatyAnswer")))
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("GitHub", style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.SemiBold))
                        Spacer(Modifier.height(2.dp))
                        Text("github.com/Townrain/FloatyAnswer", style = DW.BodySmall.copy(color = t.p, fontFamily = FontFamily.Monospace))
                    }
                    Text("↗", style = DW.LabelLarge.copy(color = t.osv))
                }
            }
        }
    }
}

@Composable
private fun AboutRow(t: Th, label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = DW.BodySmall.copy(color = t.osv))
        Spacer(Modifier.width(16.dp))
        Text(
            value,
            style = DW.BodySmall.copy(
                color = t.ob,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.End
            ),
            modifier = Modifier.weight(1f)
        )
    }
}
