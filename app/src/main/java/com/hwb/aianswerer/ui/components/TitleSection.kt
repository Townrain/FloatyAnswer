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

/** Reusable FloatyAnswer wordmark for the collapsing top bar. */
@Composable
internal fun HomeBrandTitle(t: Th, compact: Boolean, modifier: Modifier = Modifier) {
    val floatySize = if (compact) 21.sp else if (t.isMiuix) 36.sp else 38.sp
    val floatyLineHeight = if (compact) 26.sp else 44.sp
    val answerSize = if (compact) 16.sp else if (t.isMiuix) 24.sp else 26.sp
    val answerLineHeight = if (compact) 22.sp else 32.sp
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row {
            if (t.isMiuix) {
                Text(
                    "Floaty",
                    style = DW.DisplayLarge.copy(
                        color = t.ob,
                        fontSize = floatySize,
                        lineHeight = floatyLineHeight,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                        letterSpacing = (-0.8).sp
                    ),
                    modifier = Modifier.alignByBaseline()
                )
            } else {
                val opticalBrush = Brush.linearGradient(listOf(t.ob, t.p), Offset.Zero, Offset(240f, 120f))
                Text(
                    "Floaty",
                    style = DW.DisplayLarge.copy(
                        brush = opticalBrush,
                        fontFamily = t.displayFont,
                        fontSize = floatySize,
                        lineHeight = floatyLineHeight,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        letterSpacing = (-0.8).sp
                    ),
                    modifier = Modifier.alignByBaseline()
                )
            }
            Text(
                "Answer",
                style = DW.TitleMedium.copy(
                    color = t.p,
                    fontFamily = t.displayFont,
                    fontSize = answerSize,
                    lineHeight = answerLineHeight,
                    fontWeight = if (t.isMiuix) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp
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
        Box(Modifier.background(t.bg1)) {
            HomeBrandTitle(
                t = t,
                compact = false,
                modifier = Modifier.fillMaxWidth().padding(top = 52.dp, bottom = 12.dp, start = 28.dp, end = 28.dp)
            )
        }
    }
}
