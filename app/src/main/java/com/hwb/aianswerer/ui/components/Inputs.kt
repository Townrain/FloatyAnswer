package com.hwb.aianswerer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.theme.*

@Composable
fun AppTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String = "",
    isPassword: Boolean = false,
    singleLine: Boolean = true,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkMode.current
    val textColor = if (isDark) TextDarkPrimary else TextDark
    val placeholderColor = if (isDark) TextDarkSecondary else TextTertiary
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = TouchMin)
            .clip(RoundedCornerShape(InputRadius))
            .background(if (isDark) GlassDark else InputBackground)
            .then(
                if (isDark) Modifier.border(0.5.dp, GlassDarkBorder, RoundedCornerShape(InputRadius))
                else Modifier.border(0.5.dp, InputBorder, RoundedCornerShape(InputRadius))
            )
            .padding(horizontal = Spacing.lg, vertical = Spacing.sm)
    ) {
        Column {
            Text(
                text = label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isDark) TextDarkTertiary else TextTertiary,
                maxLines = 1
            )
            Spacer(Modifier.height(Spacing.xs))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (singleLine) Spacing.lg else Spacing.xxl)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = placeholderColor,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = singleLine,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = textColor),
                    cursorBrush = SolidColor(PremiumPrimary)
                )
            }
        }
    }
}

@Composable
fun PremiumRadioOption(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean = true
) {
    val isDark = LocalIsDarkMode.current

    val indicatorColor by animateColorAsState(
        targetValue = if (selected) PremiumPrimary else Color.Transparent,
        animationSpec = spring(dampingRatio = 0.35f, stiffness = 450f),
        label = "radio_color"
    )
    val borderColor = if (selected) PremiumPrimary else {
        if (isDark) GlassDarkBorder else InputBorder
    }
    val textColor = when {
        !enabled -> if (isDark) TextDarkTertiary else TextTertiary
        isDark -> TextDarkPrimary
        else -> TextDark
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TouchMin)
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = Spacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = textColor
        )
        Box(
            modifier = Modifier
                .size(Spacing.xxl)
                .border(2.dp, borderColor, CircleShape)
                .clip(CircleShape)
                .background(indicatorColor),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Box(
                    modifier = Modifier
                        .size(Spacing.sm)
                        .clip(CircleShape)
                        .background(SurfaceKnob)
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 260)
@Composable
private fun InputsGalleryPreview() {
    Themed(LH) { t ->
        Column(
            Modifier.fillMaxWidth().background(t.bg1).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AppTextField(value = "deepseek-flash", onValueChange = {}, label = "模型 ID", placeholder = "输入模型 ID")
            PremiumRadioOption(text = "亮色", selected = true, onClick = {})
        }
    }
}
