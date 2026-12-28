package com.hwb.aianswerer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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

/** Reusable FloatyAnswer wordmark for the old static title and the new collapsing top bar. */
@Composable
internal fun HomeBrandTitle(t: Th, compact: Boolean, modifier: Modifier = Modifier) {
    val serifBrush = Brush.linearGradient(listOf(t.ob, t.p), Offset.Zero, Offset(240f, 120f))
    val floatySize = if (compact) 22.sp else 40.sp
    val floatyLineHeight = if (compact) 26.sp else 46.sp
    val answerSize = if (compact) 17.sp else 28.sp
    val answerLineHeight = if (compact) 22.sp else 34.sp
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row {
            Text(
                "Floaty",
                style = DW.DisplayLarge.copy(
                    brush = serifBrush,
                    fontSize = floatySize,
                    lineHeight = floatyLineHeight
                ),
                modifier = Modifier.alignByBaseline()
            )
            Text(
                "Answer",
                style = DW.TitleMedium.copy(
                    color = t.p,
                    fontSize = answerSize,
                    lineHeight = answerLineHeight
                ),
                modifier = Modifier.alignByBaseline()
            )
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
