package com.beyondvision.viewme

import android.app.Activity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Theme and language, as in the Windows app, and the version. */
@Composable
fun SettingsScreen(onClose: () -> Unit) {
    val activity = androidx.activity.compose.LocalActivity.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(ViewIcons.Back, stringResource(R.string.back)) }
                Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    Section(stringResource(R.string.settings_theme))
                    Choices(AppTheme.entries, Settings.theme, Settings::chooseTheme) {
                        when (it) {
                            AppTheme.System -> stringResource(R.string.theme_system)
                            AppTheme.Light -> stringResource(R.string.theme_light)
                            AppTheme.Dark -> stringResource(R.string.theme_dark)
                            AppTheme.ViewME -> stringResource(R.string.theme_viewme)
                        }
                    }

                    Section(stringResource(R.string.settings_language))
                    Choices(
                        AppLanguage.entries, Settings.language,
                        { if (it != Settings.language) { Settings.chooseLanguage(it); activity?.recreate() } },
                    ) {
                        // Each language is named in itself, so it can be found whatever the app is set to.
                        when (it) {
                            AppLanguage.System -> stringResource(R.string.language_system)
                            AppLanguage.English -> "English"
                            AppLanguage.Spanish -> "Español"
                            AppLanguage.French -> "Français"
                        }
                    }

                    Section(stringResource(R.string.settings_about))
                    Text(
                        "ViewME  ·  " + stringResource(R.string.version, BuildConfig.VERSION_NAME),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Text(
                        stringResource(R.string.about_offline),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun Section(title: String) {
    Spacer(Modifier.height(16.dp))
    HorizontalDivider()
    Text(
        title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun <T> Choices(options: List<T>, selected: T, onPick: (T) -> Unit, label: @Composable (T) -> String) {
    Column(Modifier.selectableGroup()) {
        options.forEach { option ->
            Row(
                Modifier.fillMaxWidth().height(48.dp)
                    .selectable(selected = option == selected, onClick = { onPick(option) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = option == selected, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(label(option), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
