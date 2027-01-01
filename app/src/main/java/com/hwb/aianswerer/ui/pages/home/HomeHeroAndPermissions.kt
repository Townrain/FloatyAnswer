package com.hwb.aianswerer.ui.pages.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.R
import com.hwb.aianswerer.capture.shizuku.ShizukuManager
import com.hwb.aianswerer.capture.shizuku.ShizukuStatus
import com.hwb.aianswerer.ui.components.BadgeTone
import com.hwb.aianswerer.ui.components.V19ActionButton
import com.hwb.aianswerer.ui.components.V19FlushCard
import com.hwb.aianswerer.ui.components.V19MicroBadge
import com.hwb.aianswerer.ui.components.V19StatusDot
import com.hwb.aianswerer.ui.components.hairlineBorder
import com.hwb.aianswerer.ui.components.warnColor
import com.hwb.aianswerer.ui.pages.HomeReadinessSummary
import com.hwb.aianswerer.ui.pages.ReadinessItemId
import com.hwb.aianswerer.ui.pages.ReadinessSeverity
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th
import com.hwb.aianswerer.ui.theme.contrastOnColor
import com.hwb.aianswerer.ui.theme.mix

@Composable
internal fun HomeHeroCard(
    t: Th,
    isRunning: Boolean,
    modelConfigured: Boolean,
    allPermissionsReady: Boolean,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ksuRunning = isRunning && t.isMiuix
    val bgBrush = when {
        ksuRunning -> {
            val mintBg = t.mix(Color(0xFFDFFAE4), Color(0xFF122D1E))
            Brush.linearGradient(listOf(mintBg, mintBg))
        }
        isRunning -> Brush.linearGradient(listOf(Color(0xFF159B62), Color(0xFF34C484)), Offset.Zero, Offset(900f, 360f))
        !modelConfigured -> {
            val mutedA = t.mix(Color(0xFF747982), Color(0xFF2C2E33))
            val mutedB = t.mix(Color(0xFF8E939D), Color(0xFF3A3D45))
            Brush.linearGradient(listOf(mutedA, mutedB), Offset.Zero, Offset(900f, 360f))
        }
        t.isMiuix -> Brush.linearGradient(listOf(t.p, t.p), Offset.Zero, Offset(900f, 360f))
        else -> Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset(900f, 360f))
    }
    val fg = when {
        ksuRunning -> t.mix(Color(0xFF0E2918), Color(0xFFE6FCEF))
        isRunning || !modelConfigured -> Color.White
        else -> t.p.contrastOnColor()
    }
    val iconTileBg = when {
        ksuRunning -> t.mix(Color(0xFF22C55E).copy(alpha = 0.22f), Color(0xFF34D399).copy(alpha = 0.24f))
        else -> fg.copy(alpha = 0.20f)
    }
    val iconFg = if (ksuRunning) t.mix(Color(0xFF15803D), Color(0xFF4ADE80)) else fg
    val statusDotColor = when {
        ksuRunning -> t.mix(Color(0xFF22C55E), Color(0xFF4ADE80))
        isRunning -> Color(0xFF7CF7A0)
        !modelConfigured -> Color(0xFFF87171)
        allPermissionsReady -> fg
        else -> Color(0xFFFCD34D)
    }
    val statusLabel = stringResource(when {
        isRunning -> R.string.home_status_running
        !modelConfigured -> R.string.home_status_not_configured
        allPermissionsReady -> R.string.home_status_ready
        else -> R.string.home_status_permission_required
    })
    val shape = RoundedCornerShape(if (t.isMiuix) 20.dp else 24.dp)
    val heroShadow = when {
        !modelConfigured && !isRunning -> 0.dp
        t.isMiuix -> 0.dp
        else -> 14.dp
    }
    val heroBorderMod = if (t.isLiquidGlass && t.ch.rimOnP.alpha > 0.001f) {
        Modifier.border(1.dp, t.ch.rimOnP, shape)
    } else {
        Modifier
    }
    val glowK = t.ch.glow.coerceIn(0f, 1f)
    val shadowBaseColor = if (isRunning) Color(0xFF159B62) else t.p
    val heroShadowMod = if (heroShadow > 0.dp && glowK > 0.01f) {
        Modifier.shadow(
            heroShadow,
            shape,
            ambientColor = shadowBaseColor.copy(alpha = 0.32f * glowK),
            spotColor = shadowBaseColor.copy(alpha = 0.38f * glowK)
        )
    } else {
        Modifier
    }

    Row(
        modifier
            .fillMaxWidth()
            .then(heroShadowMod)
            .clip(shape)
            .background(bgBrush)
            .then(heroBorderMod)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(iconTileBg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isRunning) "■" else "▶",
                style = DW.TitleMedium.copy(color = iconFg, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(when {
                    isRunning -> R.string.button_stop_mode
                    !modelConfigured -> R.string.button_start_mode_disabled
                    else -> R.string.button_start_mode
                }),
                style = DW.TitleMedium.copy(color = fg, fontSize = 16.5.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = DW.LabelSmall.copy(color = fg.copy(alpha = 0.90f), fontSize = 11.sp, letterSpacing = 0.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(fg.copy(alpha = 0.18f))
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            V19StatusDot(statusDotColor, size = 6.dp)
            Text(
                text = statusLabel,
                style = DW.LabelSmall.copy(color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            )
        }
    }
}

@Composable
internal fun HomePermissionCard(
    t: Th,
    readiness: HomeReadinessSummary,
    onItemAction: (ReadinessItemId) -> Unit,
    modifier: Modifier = Modifier,
    expandSignal: Int = 0
) {
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(expandSignal) {
        if (expandSignal > 0) expanded = true
    }
    val chevRot by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 420f),
        label = "permChev"
    )
    V19FlushCard(
        t = t,
        cornerRadius = 16.dp,
        modifier = modifier
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                V19StatusDot(if (readiness.allReady) t.ok else t.warnColor(), size = 7.dp)
                Text(
                    text = if (readiness.allReady) {
                        "运行环境就绪 (${readiness.readyCount}/${readiness.totalCount})"
                    } else {
                        "运行环境待检查 (${readiness.readyCount}/${readiness.totalCount})"
                    },
                    style = DW.LabelMedium.copy(color = t.ob, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (expanded) "收起" else "详情", style = DW.LabelSmall.copy(color = t.osv, fontSize = 11.sp))
                Text(
                    "▾",
                    style = DW.LabelMedium.copy(color = t.osv),
                    modifier = Modifier.graphicsLayer { rotationZ = chevRot }
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = 500f)) + fadeOut(tween(140))
        ) {
            Column(Modifier.fillMaxWidth()) {
                HorizontalDivider(color = t.hairlineBorder(), thickness = 0.5.dp)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    readiness.items.forEach { item ->
                        val tone = when (item.severity) {
                            ReadinessSeverity.OK -> BadgeTone.OK
                            ReadinessSeverity.WARN -> BadgeTone.WARN
                            ReadinessSeverity.ERR -> BadgeTone.ERR
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                style = DW.BodySmall.copy(color = t.ob, fontSize = 12.sp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                V19MicroBadge(item.badgeText, t, tone = tone)
                                if (item.actionLabel != null) {
                                    V19ActionButton(
                                        text = item.actionLabel,
                                        t = t,
                                        primary = true,
                                        onClick = { onItemAction(item.id) }
                                    )
                                }
                            }
                        }
                    }
                    if (!readiness.note.isNullOrBlank()) {
                        HorizontalDivider(color = t.hairlineBorder().copy(alpha = 0.6f), thickness = 0.5.dp)
                        Text(
                            text = "注：${readiness.note}",
                            style = DW.LabelSmall.copy(color = t.osv, fontSize = 10.5.sp, lineHeight = 15.sp, letterSpacing = 0.sp)
                        )
                    }
                }
            }
        }
    }
}

internal fun handleReadinessItemAction(
    context: Context,
    itemId: ReadinessItemId,
    shizukuStatus: ShizukuStatus
) {
    when (itemId) {
        ReadinessItemId.OVERLAY -> {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        ReadinessItemId.SHIZUKU -> {
            when (shizukuStatus) {
                ShizukuStatus.PERMISSION_REQUIRED -> {
                    ShizukuManager.requestPermission(context) { granted ->
                        if (!granted) {
                            Toast.makeText(context, "未获得 Shizuku 授权，可在 Shizuku 应用中手动开启", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                ShizukuStatus.NOT_RUNNING -> {
                    if (!ShizukuManager.openShizukuApp(context)) {
                        Toast.makeText(context, "无法拉起 Shizuku，请手动打开", Toast.LENGTH_SHORT).show()
                    }
                }
                else -> Unit
            }
        }
        ReadinessItemId.ROOT_COMPATIBILITY -> Unit
        ReadinessItemId.ACCESSIBILITY -> {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
        ReadinessItemId.NOTIFICATIONS -> {
            runCatching {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }
}
