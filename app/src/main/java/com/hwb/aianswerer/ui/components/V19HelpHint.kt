package com.hwb.aianswerer.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hwb.aianswerer.ui.theme.DW
import com.hwb.aianswerer.ui.theme.Th

/** A compact, accessible question-mark action that opens an explanation dialog. */
@Composable
internal fun V19HelpHint(
    title: String,
    message: String,
    t: Th,
    modifier: Modifier = Modifier
) {
    var showDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .size(30.dp)
            .semantics { contentDescription = "了解$title" }
            .clickable(role = Role.Button) { showDialog = true },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(17.dp)
                .background(t.subtleSurface(), CircleShape)
                .border(1.dp, t.hairlineBorder(), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Text("?", style = DW.LabelSmall.copy(color = t.p, fontSize = 11.sp, fontWeight = FontWeight.Bold))
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(title, style = DW.TitleMedium.copy(color = t.ob, fontWeight = FontWeight.Bold)) },
            text = { Text(message, style = DW.BodyMedium.copy(color = t.osv, lineHeight = 21.sp)) },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("知道了", color = t.p)
                }
            },
            containerColor = t.solidCardSurface()
        )
    }
}
