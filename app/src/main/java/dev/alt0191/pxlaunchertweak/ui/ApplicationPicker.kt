package dev.alt0191.pxlaunchertweak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.prefs.Options
import dev.alt0191.pxlaunchertweak.prefs.Selection

private enum class AppFilter {
    ALL,
    ALGORITHM,
    SYSTEM,
    SELECTED,
}

@Composable
internal fun ApplicationPicker(
    apps: List<AppEntry>?,
    draft: Options,
    update: (Options) -> Unit,
    back: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(AppFilter.ALL) }
    val selection = draft.selection
    val eligible = apps.orEmpty().filter { it.algorithmAdapted }
    val count = eligible.count { selection.includes(it.pkg) }
    val invertedCount = eligible.count { selection.includes(it.pkg) && draft.inverts(it.pkg) }
    val matches =
        remember(apps, query) {
            val text = query.trim()
            apps.orEmpty().filter { it.label.contains(text, true) || it.pkg.contains(text, true) }
        }
    val filtered =
        when (filter) {
            AppFilter.ALL -> matches
            AppFilter.ALGORITHM -> matches.filter { it.algorithmAdapted }
            AppFilter.SYSTEM -> matches.filter { it.selfAdapted }
            AppFilter.SELECTED -> matches.filter { it.algorithmAdapted && selection.includes(it.pkg) }
        }
    val targets = filtered.filter { it.algorithmAdapted }
    fun select(include: Boolean) {
        val result =
            if (
                query.isBlank() &&
                    ((include && (filter == AppFilter.ALL || filter == AppFilter.ALGORITHM)) ||
                        (!include && filter != AppFilter.SYSTEM))
            ) {
                Selection(include)
            } else {
                targets.fold(selection) { current, entry -> current.choose(entry.pkg, include) }
            }
        val cleared =
            if (include) emptySet()
            else if (query.isBlank() && (filter == AppFilter.ALL || filter == AppFilter.ALGORITHM))
                eligible.mapTo(mutableSetOf()) { it.pkg }
            else targets.mapTo(mutableSetOf()) { it.pkg }
        update(draft.copy(selection = result, inverted = draft.inverted - cleared))
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp)) {
        PageHeader(R.string.apps, back) {
            FilledTonalButton(onClick = back) { Text(stringResource(R.string.done)) }
        }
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
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppFilter.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = {
                        Text(
                            stringResource(
                                when (item) {
                                    AppFilter.ALL -> R.string.filter_all
                                    AppFilter.ALGORITHM -> R.string.filter_algorithm
                                    AppFilter.SYSTEM -> R.string.filter_system
                                    AppFilter.SELECTED -> R.string.filter_selected
                                }
                            )
                        )
                    },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.apps_selected_masks, count, eligible.size, invertedCount),
                modifier = Modifier.weight(1f).padding(start = 8.dp),
                style = MaterialTheme.typography.labelLarge,
                color = c.onSurfaceVariant,
            )
            if (filter != AppFilter.SYSTEM && filter != AppFilter.SELECTED)
                TextButton(
                    onClick = { select(true) },
                    enabled = targets.isNotEmpty(),
                ) {
                    Text(stringResource(R.string.all))
                }
            TextButton(
                onClick = { select(false) },
                enabled = targets.isNotEmpty() && !(filter == AppFilter.SYSTEM),
            ) {
                Text(stringResource(R.string.none))
            }
        }
        Text(
            if (selection.selectedByDefault) stringResource(R.string.new_auto)
            else stringResource(R.string.new_manual),
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, bottom = 10.dp),
        )
        Text(
            stringResource(R.string.reverse_mask_hint),
            style = MaterialTheme.typography.bodySmall,
            color = c.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, bottom = 10.dp),
        )
        if (filtered.isEmpty()) {
            Text(
                stringResource(
                    when {
                        apps == null -> R.string.loading
                        apps.isEmpty() -> R.string.no_apps
                        filter == AppFilter.SELECTED && count == 0 -> R.string.no_selection
                        else -> R.string.no_results
                    }
                ),
                modifier = Modifier.padding(20.dp),
            )
        }
        LazyColumn(
            Modifier.weight(1f).clip(RoundedCornerShape(25.dp)),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(filtered, key = { it.pkg }) { app ->
                val enabled = app.algorithmAdapted
                val checked = enabled && selection.includes(app.pkg)
                val modifier =
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(
                            when {
                                checked -> c.secondaryContainer.copy(alpha = .50f)
                                app.selfAdapted -> c.surfaceContainerHigh
                                else -> c.surfaceContainerLowest
                            }
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                Row(modifier, verticalAlignment = Alignment.CenterVertically) {
                    LocalIcon(
                        app,
                        draft.algorithm,
                        44.dp,
                        inverted = checked && draft.inverts(app.pkg),
                    )
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                app.label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            AdaptationBadge(app.selfAdapted)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                app.pkg,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = c.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            if (enabled) {
                                Spacer(Modifier.width(6.dp))
                                FilterChip(
                                    selected = draft.inverts(app.pkg),
                                    enabled = checked,
                                    onClick = {
                                        update(draft.invert(app.pkg, !draft.inverts(app.pkg)))
                                    },
                                    label = {
                                        Text(
                                            stringResource(R.string.reverse_mask),
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    },
                                )
                            }
                        }
                    }
                    if (enabled)
                        Checkbox(
                            checked,
                            onCheckedChange = {
                                update(draft.copy(selection = selection.choose(app.pkg, it)))
                            },
                            modifier = Modifier.label(app.label),
                        )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}
