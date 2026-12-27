package com.hwb.aianswerer.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.hwb.aianswerer.R
import com.hwb.aianswerer.config.AppConfig
import com.hwb.aianswerer.ui.components.PremiumDialog
import com.hwb.aianswerer.ui.components.PremiumRadioOption
import com.hwb.aianswerer.ui.theme.LH
import com.hwb.aianswerer.ui.theme.Themed

@Composable
fun LanguageSelectionDialog(
    onDismiss: () -> Unit,
    onLanguageConfirmed: () -> Unit
) {
    val isPreview = LocalInspectionMode.current
    val currentLanguage = if (isPreview) AppConfig.LANGUAGE_ZH else AppConfig.getLanguage()
    var selectedLanguage by remember { mutableStateOf(currentLanguage) }

    PremiumDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.dialog_language_title),
        confirmText = stringResource(R.string.dialog_language_confirm),
        onConfirm = {
            if (!isPreview) {
                AppConfig.saveLanguage(selectedLanguage)
                AppConfig.setFirstLaunchComplete()
            }
            onLanguageConfirmed()
        },
        dismissText = stringResource(R.string.dialog_language_cancel),
        onDismissAction = {
            if (!isPreview) {
                AppConfig.saveLanguage(AppConfig.LANGUAGE_ZH)
                AppConfig.setFirstLaunchComplete()
            }
            onDismiss()
        },
        content = {
            PremiumRadioOption(
                text = stringResource(R.string.language_zh_label),
                selected = selectedLanguage == AppConfig.LANGUAGE_ZH,
                onClick = { selectedLanguage = AppConfig.LANGUAGE_ZH }
            )
            PremiumRadioOption(
                text = stringResource(R.string.language_en_label),
                selected = selectedLanguage == AppConfig.LANGUAGE_EN,
                onClick = { selectedLanguage = AppConfig.LANGUAGE_EN }
            )
            PremiumRadioOption(
                text = stringResource(R.string.language_system_label),
                selected = selectedLanguage == AppConfig.LANGUAGE_SYSTEM,
                onClick = { selectedLanguage = AppConfig.LANGUAGE_SYSTEM }
            )
        }
    )
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun LanguageSelectionDialogPreview() {
    Themed(LH) { LanguageSelectionDialog(onDismiss = {}, onLanguageConfirmed = {}) }
}
