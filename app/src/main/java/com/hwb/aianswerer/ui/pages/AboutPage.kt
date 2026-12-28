package com.hwb.aianswerer.ui.pages

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.hwb.aianswerer.BuildConfig
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.navigation.CollapsingTopAppBar
import com.hwb.aianswerer.ui.navigation.LocalTopBarBackdrop
import com.hwb.aianswerer.ui.navigation.collapsingTopBarNestedScroll
import com.hwb.aianswerer.ui.navigation.layerBackdropIfNotNull
import com.hwb.aianswerer.ui.navigation.rememberCollapsingTopBarState
import com.hwb.aianswerer.ui.navigation.tabEntrance
import com.hwb.aianswerer.ui.theme.*

// =============================================================================
// Previews
// =============================================================================
@Preview(showSystemUi = true, showBackground = true, name = "关于 — Light")
@Composable private fun AboutLightPreview() { Themed { AboutPage(it) } }

@Preview(showSystemUi = true, showBackground = true, name = "关于 — Dark")
@Composable private fun AboutDarkPreview() { Themed(DH) { AboutPage(it) } }

// =============================================================================
// About Page
// =============================================================================
@Composable
fun AboutPage(t: Th, bottomInset: Dp = 0.dp) {
    val scrollState = rememberScrollState()
    val topBarState = rememberCollapsingTopBarState(scrollState, estimatedLargeTitleHeight = 46.dp)
    val topBackdrop = LocalTopBarBackdrop.current
    val density = LocalDensity.current
    val contentTopPadding = with(density) { topBarState.expandedHeightPx.toDp() } + 16.dp
    Box(Modifier.fillMaxSize()) {
        // 独立预览（无 AppTabsHost 提供 topBackdrop）时补画同款渐变底板；真实 App 内由共享底板绘制，不重复。
        PageBackground(topBackdrop, t)
        // 背景渐变由 AppTabsHost 共享静态底板常驻绘制；页面根节点保持透明，整页横移时不会出现底色接缝。
        // 顶部采集层在 AppTabsHost 中通过 topBackdrop.onDraw 先补画同款渐变再录页面内容。
        Box(Modifier.fillMaxSize().layerBackdropIfNotNull(topBackdrop)) {
            Column(
                Modifier.fillMaxSize()
                    .collapsingTopBarNestedScroll(topBarState)
                    .verticalScroll(scrollState)
                    .padding(top = contentTopPadding)
            ) {

            // App icon
            Box(Modifier.align(Alignment.CenterHorizontally).tabEntrance(1)) {
                Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp))
                    .background(Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset.Infinite)),
                    contentAlignment = Alignment.Center) {
                    Text("AI", style = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White))
                }
            }

            Spacer(Modifier.height(16.dp))
            Text("FloatyAnswer", style = DW.TitleLarge.copy(color = t.ob, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.align(Alignment.CenterHorizontally).tabEntrance(1))

            Spacer(Modifier.height(36.dp))

            // 应用简介
            Glass(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).tabEntrance(2), t) {
                Text("应用简介", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 8.dp))
                Text("FloatyAnswer 是一款 Android 端智能答题助手，支持截图识别题目、多模型并行作答、联网搜索增强。通过悬浮窗实现一键截屏与答案展示，覆盖单选、多选、填空、问答等题型。",
                    style = DW.BodySmall.copy(color = t.ob, lineHeight = 20.sp))
            }

            // 版本信息
            Glass(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).tabEntrance(3), t) {
                Text("版本信息", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 8.dp))
                AboutRow(t, "版本号", "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                Sep(t)
                AboutRow(t, "构建工具", "Gradle 8.9 · AGP 8.7.3")
                Sep(t)
                AboutRow(t, "Kotlin", "2.1.20")
                Sep(t)
                AboutRow(t, "最低支持", "Android 10 (API 29)")
            }

            // 核心依赖
            Glass(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).tabEntrance(4), t) {
                Text("核心第三方库", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 8.dp))
                AboutRow(t, "UI 框架", "Jetpack Compose + Material3")
                Sep(t)
                AboutRow(t, "网络", "OkHttp 4.12")
                Sep(t)
                AboutRow(t, "序列化", "Gson 2.10")
                Sep(t)
                AboutRow(t, "存储", "MMKV 1.3.9")
                Sep(t)
                AboutRow(t, "OCR", "MLKit Text Recognition")
                Sep(t)
                AboutRow(t, "加密", "AndroidX Security-Crypto")
            }

            // GitHub
            Glass(Modifier.padding(horizontal = 20.dp).padding(bottom = 12.dp).tabEntrance(5), t) {
                val ctx = LocalContext.current
                Text("开源地址", style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 8.dp))
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(t.p.copy(alpha = if (t.isLight) 0.08f else 0.1f))
                    .clickable {
                        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://github.com/Townrain/FloatyAnswer")))
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("GitHub", style = DW.BodyMedium.copy(color = t.ob, fontWeight = FontWeight.Medium))
                        Spacer(Modifier.height(2.dp))
                        Text("github.com/Townrain/FloatyAnswer", style = DW.BodySmall.copy(color = t.p))
                    }
                    Text("↗", style = DW.LabelLarge.copy(color = t.osv))
                }
            }

                // 给底部液态玻璃标签栏留出空间，避免滚到底时最后一张卡片被遮挡。
                Spacer(Modifier.height(40.dp + bottomInset))
            }
        }
        CollapsingTopAppBar(
            t = t,
            title = "关于",
            state = topBarState,
            backdrop = topBackdrop,
            modifier = Modifier.align(Alignment.TopCenter).zIndex(10f)
        )
    }
}

@Composable
private fun AboutRow(t: Th, label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = DW.BodyMedium.copy(color = t.osv))
        Text(value, style = DW.BodyMedium.copy(color = t.ob))
    }
}
