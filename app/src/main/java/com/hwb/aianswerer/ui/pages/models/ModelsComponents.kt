package com.hwb.aianswerer.ui.pages.models

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.models.ModelCapabilityChecker
import com.hwb.aianswerer.ui.icons.LocalIcons
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.Themed

// =============================================================================
// Reusable UI components shared across provider & extension detail pages
// =============================================================================

@Composable
internal fun ModelConfigField(
    t: Th,
    label: String,
    hint: String,
    value: String,
    onValueChange: (String) -> Unit,
    isPassword: Boolean = false
) {
    var showPassword by remember { mutableStateOf(false) }
    Column {
        Text(label, style = DW.LabelSmall.copy(color = t.osv), modifier = Modifier.padding(bottom = 6.dp))
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(t.gb.copy(alpha = if (t.isLight) 0.5f else 0.06f))
                .border(1.dp, t.ac.copy(alpha = if (t.isLight) 0.25f else 0.08f), RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(hint, style = DW.BodySmall.copy(color = t.osv.copy(alpha = 0.5f)))
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = DW.BodySmall.copy(color = t.ob),
                        cursorBrush = SolidColor(t.p),
                        visualTransformation = if (isPassword && !showPassword) PasswordVisualTransformation() else VisualTransformation.None,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (isPassword && value.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(t.ac.copy(alpha = 0.12f))
                            .clickable { showPassword = !showPassword },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (showPassword) LocalIcons.VisibilityOff else LocalIcons.Visibility,
                            contentDescription = if (showPassword) "隐藏" else "显示",
                            tint = t.osv,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ModelLinkButton(t: Th, label: String, url: String) {
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    var pressed by remember { mutableStateOf(false) }
    val scale = remember { Animatable(1f) }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> { scale.snapTo(0.92f); pressed = true }
                is PressInteraction.Cancel -> { scale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f)); pressed = false }
                is PressInteraction.Release -> { /* handled below */ }
            }
        }
    }
    LaunchedEffect(pressed) {
        if (pressed) {
            kotlinx.coroutines.delay(120)
            scale.animateTo(1f, spring(dampingRatio = 0.15f, stiffness = 500f))
            pressed = false
        }
    }

    Box(
        Modifier.scale(scale.value).clip(RoundedCornerShape(12.dp))
            .background(t.p.copy(alpha = if (t.isLight) 0.08f else 0.12f))
            .border(1.dp, t.p.copy(alpha = if (t.isLight) 0.2f else 0.15f), RoundedCornerShape(12.dp))
            .clickable(interactionSource = interactionSource, indication = null) {
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            }
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(LocalIcons.Link, null, tint = t.p, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text(label, style = DW.LabelSmall.copy(color = t.p))
        }
    }
}

/**
 * 模型能力标签组件
 * 纯语言模型显示"语言"标签，多模态模型显示"视觉"+"语言"两个标签
 */
@Composable
internal fun ModelCapabilityTags(modelId: String, t: Th) {
    val isVision = remember(modelId) { ModelCapabilityChecker.isVisionModel(modelId) }

    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // 视觉标签（多模态模型才有）
        if (isVision) {
            val visionColor = Color(0xFF4A90D9)
            val visionBg = visionColor.copy(alpha = 0.15f)
            val visionFg = if (t.isLight) visionColor.copy(alpha = 0.9f) else visionColor.copy(alpha = 0.8f)
            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(visionBg).padding(horizontal = 6.dp, vertical = 2.dp)) {
                Text("视觉", style = DW.LabelSmall.copy(color = visionFg, fontSize = 9.sp, letterSpacing = 0.2.sp))
            }
        }
        // 语言标签（所有模型都有）
        val textColor = Color(0xFF34C759)
        val textBg = textColor.copy(alpha = 0.15f)
        val textFg = if (t.isLight) textColor.copy(alpha = 0.9f) else textColor.copy(alpha = 0.8f)
        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(textBg).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text("语言", style = DW.LabelSmall.copy(color = textFg, fontSize = 9.sp, letterSpacing = 0.2.sp))
        }
    }
}

// =============================================================================
// Preview — 模型页复用组件
// =============================================================================
@Preview(showBackground = true, widthDp = 390, heightDp = 320)
@Composable
private fun ModelsComponentsPreview() {
    Themed(LH) { t ->
        Column(
            Modifier.fillMaxWidth().background(t.bg1).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ModelConfigField(t, "API Host", "https://api.deepseek.com/v1", "https://api.deepseek.com/v1", {})
            ModelLinkButton(t, "获取 API Key", "https://platform.deepseek.com/api_keys")
            ModelCapabilityTags("deepseek-flash", t)
        }
    }
}
