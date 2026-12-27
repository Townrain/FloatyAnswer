package com.hwb.aianswerer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.ui.theme.*

@Composable
fun TitleSection(t: Th) {
    HomeBrandTitle(
        t = t,
        compact = false,
        modifier = Modifier.fillMaxWidth().padding(top = 52.dp, bottom = 12.dp, start = 28.dp, end = 28.dp)
    )
}

/** Reusable AI Answer wordmark for the old static title and the new collapsing top bar. */
@Composable
internal fun HomeBrandTitle(t: Th, compact: Boolean, modifier: Modifier = Modifier) {
    val titleBrush = if (t.isLight) Brush.linearGradient(listOf(t.p, t.pe), Offset.Zero, Offset.Infinite)
        else Brush.linearGradient(listOf(Dc.TitleBg1, Dc.TitleBg2, Dc.TitleBg3, Dc.TitleBg4, Dc.TitleBg5), start = Offset(0f, 0f), end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY))
    val aiSize = if (compact) 24.sp else 56.sp
    val aiLineHeight = if (compact) 28.sp else 62.sp
    val answerSize = if (compact) 16.sp else 34.sp
    val answerLineHeight = if (compact) 20.sp else 40.sp
    val gap = if (compact) 5.dp else 10.dp
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row {
            Text("AI", style = DW.DisplayLarge.copy(brush = titleBrush, fontSize = aiSize, lineHeight = aiLineHeight), modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(gap))
            Text("Answer", style = DW.HeadlineMedium.copy(brush = titleBrush, fontSize = answerSize, lineHeight = answerLineHeight), modifier = Modifier.alignByBaseline())
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun TitleSectionPreview() {
    Themed(LH) { t ->
        Box(Modifier.background(t.bg1)) { TitleSection(t) }
    }
}
