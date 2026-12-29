package com.hwb.aianswerer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.hwb.aianswerer.ui.theme.*

/** Frosted glass info card used by ImageCropActivity. */
@Composable
fun GlassInfoCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = LocalIsDarkMode.current
    val density = LocalDensity.current.density
    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isDark) Modifier.glassSurfaceDark(alpha = 0.07f, shadowElevation = 12f * density)
                else Modifier.glassSurface(alpha = 0.82f, shadowElevation = 4f * density)
            )
    ) {
        Column(modifier = Modifier.padding(Spacing.xl)) {
            if (title != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = Spacing.lg)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) TextDarkPrimary else TextDark
                    )
                }
            }
            content()
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun CardsGalleryPreview() {
    Themed(LH) { t ->
        Box(Modifier.fillMaxWidth().background(t.bg1).padding(12.dp)) {
            GlassInfoCard(title = "玻璃卡片") { Text("实时状态", color = t.ob) }
        }
    }
}
