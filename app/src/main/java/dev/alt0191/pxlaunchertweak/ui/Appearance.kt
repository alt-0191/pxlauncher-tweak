package dev.alt0191.pxlaunchertweak.ui

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.alt0191.pxlaunchertweak.R

internal enum class AppTheme(val label: Int) {
    SYSTEM(R.string.system),
    LIGHT(R.string.light),
    DARK(R.string.dark),
}

private enum class Language(val label: Int, val tag: String) {
    SYSTEM(R.string.system, ""),
    CHINESE(R.string.locale_zh, "zh-Hans"),
    ENGLISH(R.string.locale_en, "en"),
}

@Composable
internal fun Appearance(theme: AppTheme, onTheme: (AppTheme) -> Unit) {
    val context = LocalContext.current
    val manager =
        remember(context) { checkNotNull(context.getSystemService(LocaleManager::class.java)) }
    val language =
        when (manager.applicationLocales[0]?.language) {
            "zh" -> Language.CHINESE
            "en" -> Language.ENGLISH
            else -> Language.SYSTEM
        }
    var dialog by remember { mutableIntStateOf(0) }
    Section(R.string.appearance) {
        NavigationRow(
            Symbol.THEME,
            stringResource(R.string.theme),
            rowShape(first = true),
            value = stringResource(theme.label),
        ) {
            dialog = R.string.theme
        }
        NavigationRow(
            Symbol.LANGUAGE,
            stringResource(R.string.language),
            rowShape(last = true),
            value = stringResource(language.label),
        ) {
            dialog = R.string.language
        }
    }
    if (dialog != 0) {
        val appearance = dialog == R.string.theme
        val choices =
            if (appearance) AppTheme.entries.map { it.label } else Language.entries.map { it.label }
        val current = if (appearance) theme.label else language.label
        AlertDialog(
            onDismissRequest = { dialog = 0 },
            title = { Text(stringResource(dialog)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    choices.forEachIndexed { i, label ->
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 54.dp)
                                .selectable(
                                    current == label,
                                    role = Role.RadioButton,
                                    onClick = {
                                        dialog = 0
                                        if (appearance) onTheme(AppTheme.entries[i])
                                        else if (current != label) {
                                            manager.applicationLocales =
                                                LocaleList.forLanguageTags(Language.entries[i].tag)
                                        }
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = current == label, onClick = null)
                            Spacer(Modifier.width(16.dp))
                            Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = 0 }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
}
