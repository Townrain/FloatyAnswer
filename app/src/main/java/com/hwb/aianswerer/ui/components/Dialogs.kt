package com.hwb.aianswerer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hwb.aianswerer.ui.theme.*

// ═══════════════════════════════════════════════
//  Premium Dialog — Apple-style glass dialog
// ═══════════════════════════════════════════════

@Composable
fun PremiumDialog(
    onDismiss: () -> Unit,
    title: String,
    message: String? = null,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String? = null,
    onDismissAction: (() -> Unit)? = null,
    confirmTestTag: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null
) {
    val t = sandboxTheme()
    val cardShape = RoundedCornerShape(CardRadius)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // Backdrop
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = if (t.isLight) 0.42f else 0.62f))
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.90f)
                    .clip(cardShape)
                    .background(t.floatingPanelBrush())
                    .border(1.dp, t.floatingPanelBorder(), cardShape)
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() }
                    ) { /* consume click */ }
            ) {
                Column(
                    modifier = Modifier.padding(
                        start = Spacing.xxl,
                        top = Spacing.xxl,
                        end = Spacing.xxl,
                        bottom = Spacing.xxxl
                    )
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = t.ob
                    )
                    if (message != null) {
                        Spacer(Modifier.height(Spacing.sm))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = t.osv
                        )
                    }
                    if (content != null) {
                        Spacer(Modifier.height(Spacing.md))
                        content()
                    }
                    Spacer(Modifier.height(Spacing.xl))
                    Row(
                        // Keep a small clear zone around both button shadows inside
                        // the rounded dialog clip, including at the left and right edges.
                        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
                    ) {
                        if (dismissText != null) {
                            AnimatedButton(
                                text = dismissText,
                                onClick = { onDismissAction?.invoke(); onDismiss() },
                                modifier = Modifier.weight(1f),
                                variant = ButtonVariant.Glass
                            )
                        }
                        AnimatedButton(
                            text = confirmText,
                            onClick = onConfirm,
                            modifier = (if (dismissText != null) Modifier.weight(1f) else Modifier.fillMaxWidth())
                                .then(if (confirmTestTag.isNullOrBlank()) Modifier else Modifier.testTag(confirmTestTag)),
                            variant = ButtonVariant.Primary
                        )
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 560)
@Composable
private fun PremiumDialogPreview() {
    Themed(LH) { t ->
        Box(Modifier.fillMaxSize().background(t.bg1)) {
            PremiumDialog(
                onDismiss = {},
                title = "删除模型配置",
                message = "此操作不可撤销，确定继续吗？",
                confirmText = "删除",
                onConfirm = {},
                dismissText = "取消",
                onDismissAction = {}
            )
        }
    }
}
