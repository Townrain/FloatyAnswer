package com.hwb.aianswerer.ui.pages.home

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.Constants
import com.hwb.aianswerer.FloatingWindowService
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

internal enum class HomeSheet { LLM, VLM, SEARCH }

internal data class ModelChoiceItem(
    val providerId: String,
    val modelId: String,
    val providerName: String,
    val supportsTools: Boolean,
    val isVision: Boolean
)

internal fun notifyFloatingSettings(context: Context) {
    if (!FloatingWindowService.isRunning) return
    try {
        context.sendBroadcast(
            Intent(Constants.ACTION_REFRESH_SETTINGS).setPackage(context.packageName)
        )
    } catch (_: Exception) {
    }
}

@Composable
internal fun StepCardHeader(
    stepNumber: String,
    title: String,
    t: Th,
    badges: @Composable () -> Unit = {},
    trailingLink: String? = null,
    onTrailingClick: (() -> Unit)? = null
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(t.pc)
                    .border(1.dp, t.p.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber,
                    style = DW.LabelSmall.copy(
                        color = t.p,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.sp
                    )
                )
            }
            Text(
                text = title,
                style = DW.TitleMedium.copy(color = t.ob, fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            badges()
        }
        if (!trailingLink.isNullOrBlank() && onTrailingClick != null) {
            Text(
                text = trailingLink,
                style = DW.LabelMedium.copy(color = t.p, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onTrailingClick
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
        }
    }
}
