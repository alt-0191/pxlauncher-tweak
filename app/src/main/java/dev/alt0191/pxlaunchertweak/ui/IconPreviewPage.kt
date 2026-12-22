package dev.alt0191.pxlaunchertweak.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.prefs.Algorithm
import dev.alt0191.pxlaunchertweak.prefs.Options

private enum class PreviewFilter {
    ALL,
    ALGORITHM,
    SYSTEM,
}

@Composable
internal fun IconPreviewPage(
    apps: List<AppEntry>?,
    draft: Options,
    back: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(PreviewFilter.ALL) }
    var originals by rememberSaveable { mutableStateOf(false) }
    var themeOverride by rememberSaveable { mutableStateOf<AppTheme?>(null) }
    val systemDark = isSystemInDarkTheme()
    val dark =
        when (themeOverride) {
            AppTheme.LIGHT -> false
            AppTheme.DARK -> true
            else -> systemDark
        }
    val all = apps.orEmpty()
    val systemCount = all.count { it.selfAdapted }
    val algorithmCount = all.count { it.algorithmAdapted }
    val matches =
        remember(all, query) {
            val text = query.trim()
            all.filter { it.label.contains(text, true) || it.pkg.contains(text, true) }
        }
    val visible =
        when (filter) {
            PreviewFilter.ALL -> matches
            PreviewFilter.ALGORITHM -> matches.filter { it.algorithmAdapted }
            PreviewFilter.SYSTEM -> matches.filter { it.selfAdapted }
        }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        PageHeader(R.string.preview, back) {
            FilledTonalButton(onClick = { originals = !originals }) {
                Text(stringResource(if (originals) R.string.show_preview else R.string.show_original))
            }
        }
        Text(
            stringResource(R.string.preview_counts, systemCount, algorithmCount),
            style = MaterialTheme.typography.titleMedium,
            color = c.primary,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Text(
            stringResource(R.string.preview_hint),
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
        )
        TextField(
            query,
            { query = it },
            placeholder = { Text(stringResource(R.string.search_apps)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = CircleShape,
            colors =
                TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            leadingIcon = { Glyph(Symbol.SEARCH, c.onSurfaceVariant) },
            trailingIcon = {
                if (query.isNotEmpty())
                    IconButton(onClick = { query = "" }) {
                        Glyph(Symbol.CLOSE, c.onSurfaceVariant, Modifier.label(stringResource(R.string.clear)))
                    }
            },
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PreviewFilter.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = {
                        Text(
                            stringResource(
                                when (item) {
                                    PreviewFilter.ALL -> R.string.filter_all
                                    PreviewFilter.ALGORITHM -> R.string.filter_algorithm
                                    PreviewFilter.SYSTEM -> R.string.filter_system
                                }
                            )
                        )
                    },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf<AppTheme?>(null, AppTheme.LIGHT, AppTheme.DARK).forEach { item ->
                FilterChip(
                    selected = themeOverride == item,
                    onClick = { themeOverride = item },
                    label = {
                        Text(
                            stringResource(
                                when (item) {
                                    null -> R.string.system
                                    AppTheme.LIGHT -> R.string.light
                                    AppTheme.DARK -> R.string.dark
                                    AppTheme.SYSTEM -> R.string.system
                                }
                            )
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (visible.isEmpty()) {
            Text(
                stringResource(if (apps == null) R.string.loading else R.string.no_results),
                modifier = Modifier.padding(20.dp),
                color = c.onSurfaceVariant,
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(126.dp),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(visible, key = { it.pkg }) { app ->
                    PreviewCard(app, draft, originals, dark)
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(
    app: AppEntry,
    draft: Options,
    originals: Boolean,
    dark: Boolean,
) {
    val c = MaterialTheme.colorScheme
    val selected = draft.selection.includes(app.pkg)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color =
            when {
                app.selfAdapted -> c.surfaceContainerHigh
                selected -> c.primaryContainer.copy(alpha = .72f)
                else -> c.surfaceContainerLowest
            },
        tonalElevation = if (selected) 1.dp else 0.dp,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LocalIcon(
                app,
                if (originals) null else if (app.selfAdapted) Algorithm.SMART else draft.algorithm,
                68.dp,
                darkOverride = dark,
                inverted = selected && draft.inverts(app.pkg),
            )
            Text(
                app.label,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleSmall,
            )
            AdaptationBadge(app.selfAdapted)
        }
    }
}
