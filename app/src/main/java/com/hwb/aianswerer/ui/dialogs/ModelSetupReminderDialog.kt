package com.hwb.aianswerer.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.R
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed

@Composable
fun ModelSetupReminderDialog(
    onDismiss: () -> Unit,
    onGoToSettings: () -> Unit
) {
    PremiumDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.dialog_model_setup_title),
        message = stringResource(R.string.dialog_model_setup_message),
        confirmText = stringResource(R.string.dialog_model_setup_confirm),
        onConfirm = onGoToSettings,
        dismissText = stringResource(R.string.dialog_model_setup_cancel),
        onDismissAction = onDismiss
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun ModelSetupReminderDialogPreview() {
    Themed(LH) { ModelSetupReminderDialog(onDismiss = {}, onGoToSettings = {}) }
}
