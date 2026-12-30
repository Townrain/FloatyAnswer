package com.hwb.aianswerer.ui.pages.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.config.ConfigRevision
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19Switch
import com.hwb.aianswerer.ui.navigation.LocalTabPageVisible
import com.hwb.aianswerer.ui.navigation.excludeTabSwipe
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/**
 * 仅在页面激活时通过 [snapshotFlow] 监听外部 [ConfigRevision] 变化并刷新本分段状态；
 * 本分段自身写入配置后会同步更新 [handledRevision]，从而避免无效回读与跨分段整页重组。
 */
@Composable
internal fun SettingsConfigSyncEffect(
    isPreview: Boolean,
    pageActive: Boolean,
    handledRevision: MutableIntState,
    onRefresh: () -> Unit
) {
    val syncActive = pageActive || LocalTabPageVisible.current
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    LaunchedEffect(syncActive, isPreview) {
        if (isPreview || !syncActive) return@LaunchedEffect
        if (ConfigRevision.current != handledRevision.intValue) {
            currentOnRefresh()
            handledRevision.intValue = ConfigRevision.current
        }
        snapshotFlow { ConfigRevision.current }.collect { rev ->
            if (rev == handledRevision.intValue) return@collect
            currentOnRefresh()
            handledRevision.intValue = rev
        }
    }
}

@Composable
internal fun CardTitleRow(title: String, t: Th, trailingText: String? = null) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = DW.LabelLarge.copy(color = t.ob, fontWeight = FontWeight.Bold, fontSize = 13.5.sp))
        if (!trailingText.isNullOrBlank()) {
            Text(trailingText, style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp))
        }
    }
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    t: Th,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                title,
                style = DW.BodyMedium.copy(
                    color = if (enabled) t.ob else t.osv.copy(alpha = 0.6f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                )
            )
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = DW.LabelSmall.copy(
                    color = if (enabled) t.osv else t.osv.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    letterSpacing = 0.sp
                )
            )
        }
        V19Switch(checked = checked, t = t, enabled = enabled, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun SettingsSliderBlock(
    title: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    t: Th,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit
) {
    Column(Modifier.excludeTabSwipe().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = DW.BodySmall.copy(
                    color = if (enabled) t.ob else t.osv.copy(alpha = 0.55f),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp
                )
            )
            V19MicroBadge(valueText, t, tone = BadgeTone.ACCENT, mono = true)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = range,
            steps = steps,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = if (enabled) t.p else t.osv.copy(alpha = 0.4f),
                activeTrackColor = if (enabled) t.p else t.p.copy(alpha = 0.3f),
                inactiveTrackColor = t.to
            )
        )
    }
}
