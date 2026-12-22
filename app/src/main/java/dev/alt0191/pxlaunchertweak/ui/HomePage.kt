package dev.alt0191.pxlaunchertweak.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.alt0191.pxlaunchertweak.Compatibility
import dev.alt0191.pxlaunchertweak.Diagnostics
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.prefs.Algorithm
import dev.alt0191.pxlaunchertweak.prefs.Options
import dev.alt0191.pxlaunchertweak.prefs.SettingsStore

@Composable
internal fun HomePage(
    apps: List<AppEntry>?,
    draft: Options,
    supported: Boolean,
    summary: String,
    report: Diagnostics?,
    scroll: ScrollState,
    theme: AppTheme,
    onTheme: (AppTheme) -> Unit,
    onDiagnostics: () -> Unit,
    update: (Options) -> Unit,
    onApps: () -> Unit,
    onPreview: () -> Unit,
    onAbout: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = 24.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-1).sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onAbout) {
                Glyph(
                    Symbol.HELP,
                    c.onSurfaceVariant,
                    Modifier.size(25.dp).label(stringResource(R.string.about)),
                )
            }
        }
        LauncherPanel(supported, summary, report, onDiagnostics)
        Section(R.string.launcher_features) {
            ToggleRow(
                Symbol.MOTION,
                R.string.motion,
                R.string.motion_summary,
                draft.animations,
                rowShape(first = true),
            ) {
                update(draft.copy(animations = it))
            }
            Column {
                ToggleRow(
                    Symbol.PALETTE,
                    R.string.icons,
                    R.string.icons_summary,
                    draft.icons,
                    rowShape(last = !draft.icons),
                ) {
                    update(draft.copy(icons = it))
                }
                AnimatedVisibility(draft.icons) {
                    Column(
                        Modifier.padding(top = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        IconStyles(apps, draft, update, onPreview)
                        NavigationRow(
                            Symbol.APPS,
                            stringResource(R.string.apps),
                            rowShape(last = true),
                            value =
                                if (apps == null) stringResource(R.string.loading)
                                else
                                    run {
                                        val eligible = apps.filter { it.algorithmAdapted }
                                        stringResource(
                                            R.string.app_count,
                                            eligible.count {
                                                draft.selection.includes(it.pkg)
                                            },
                                            eligible.size,
                                        )
                                    },
                            onClick = onApps,
                        )
                    }
                }
            }
        }
        Appearance(theme, onTheme)
    }
}

@Composable
private fun LauncherPanel(
    supported: Boolean,
    summary: String,
    report: Diagnostics?,
    open: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val desktop = SettingsStore.desktop
    val ready = SettingsStore.launcherScoped && supported
    val trouble = !supported || (report?.issues ?: 0) > 0
    val status =
        when {
            !supported -> summary
            !ready -> summary
            report == null -> stringResource(R.string.connected)
            report.issues > 0 -> stringResource(R.string.need_attention)
            report.registered == 0 -> stringResource(R.string.hook_off)
            else -> stringResource(R.string.active)
        }
    val ink = if (trouble) c.onErrorContainer else c.onPrimaryContainer
    Surface(
        onClick = open,
        shape = RoundedCornerShape(30.dp),
        color = if (trouble) c.errorContainer else c.primaryContainer,
        contentColor = ink,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(top = 20.dp, bottom = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box(
                    Modifier.size(9.dp)
                        .background(
                            ink.copy(alpha = if (ready || trouble) 1f else .55f),
                            CircleShape,
                        )
                )
                Text(status, style = MaterialTheme.typography.labelLarge)
            }
            Text(
                desktop?.let { stringResource(R.string.host_label, it.label, it.version) }
                    ?: stringResource(R.string.set_desktop),
                modifier = Modifier.padding(top = 5.dp),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (ready && report == null) Text(summary, style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider(Modifier.padding(top = 15.dp), color = ink.copy(alpha = .16f))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.diagnostics),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (report != null && report.registered > 0) {
                    Text(
                        if (trouble)
                            pluralStringResource(
                                R.plurals.issue_count,
                                report.issues,
                                report.issues,
                            )
                        else
                            pluralStringResource(
                                R.plurals.hit_count,
                                report.triggered.size,
                                report.triggered.size,
                                report.registered,
                            ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                Glyph(Symbol.NEXT, ink, Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun ToggleRow(
    icon: Symbol,
    title: Int,
    description: Int,
    checked: Boolean,
    shape: RoundedCornerShape,
    onChange: (Boolean) -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Surface(shape = shape, color = c.surfaceContainerLowest) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(checked, role = Role.Switch, onValueChange = onChange)
                .padding(horizontal = 18.dp, vertical = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(icon, if (checked) c.primary else c.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    stringResource(description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.onSurfaceVariant,
                )
            }
            Switch(checked, onCheckedChange = null)
        }
    }
}

@Composable
private fun IconStyles(
    apps: List<AppEntry>?,
    draft: Options,
    update: (Options) -> Unit,
    onPreview: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Surface(shape = rowShape(), color = c.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Text(stringResource(R.string.algorithm), style = MaterialTheme.typography.titleSmall)
            Spacer(Modifier.height(12.dp))
            ModeButtons(draft.algorithm) { update(draft.copy(algorithm = it)) }
            Text(
                stringResource(
                    when (draft.algorithm) {
                        Algorithm.SMART -> R.string.smart_hint
                        Algorithm.TONAL -> R.string.tonal_hint
                        Algorithm.HIGH_CONTRAST -> R.string.contrast_hint
                    }
                ),
                modifier = Modifier.padding(top = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = c.onSurfaceVariant,
            )
            SampleStrip(apps, draft, onPreview)
        }
    }
}

@Composable
private fun ModeButtons(mode: Algorithm, update: (Algorithm) -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        for (item in Algorithm.entries) {
            val active = mode == item
            val left = if (active || item == Algorithm.SMART) 24.dp else 5.dp
            val right = if (active || item == Algorithm.HIGH_CONTRAST) 24.dp else 5.dp
            val color = if (active) c.onPrimary else c.onSurface
            Row(
                Modifier.weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(left, right, right, left))
                    .background(if (active) c.primary else c.surfaceContainerHigh)
                    .selectable(active, role = Role.RadioButton, onClick = { update(item) })
                    .padding(horizontal = 4.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (active) {
                    Glyph(Symbol.CHECK, color, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    stringResource(
                        when (item) {
                            Algorithm.SMART -> R.string.smart
                            Algorithm.TONAL -> R.string.tonal
                            Algorithm.HIGH_CONTRAST -> R.string.high_contrast
                        }
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    color = color,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
internal fun ApplyBar(supported: Boolean, confirmed: Boolean) {
    val store = SettingsStore
    val c = MaterialTheme.colorScheme
    val ready = supported && store.launcherScoped && confirmed
    AnimatedVisibility(store.draft != store.applied || store.saving) {
        Surface(
            color = c.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalIconButton(
                    onClick = { store.draft = store.applied },
                    enabled = !store.saving,
                    modifier = Modifier.size(52.dp),
                ) {
                    Glyph(
                        Symbol.RESTORE,
                        LocalContentColor.current,
                        Modifier.label(stringResource(R.string.discard)),
                    )
                }
                if (ready) {
                    Button(
                        onClick = store::applyChanges,
                        enabled = !store.saving,
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    ) {
                        Glyph(Symbol.RELOAD, LocalContentColor.current, Modifier.size(19.dp))
                        Spacer(Modifier.width(9.dp))
                        Text(
                            stringResource(if (store.saving) R.string.saving else R.string.apply),
                            textAlign = TextAlign.Center,
                        )
                    }
                } else
                    Text(
                        stringResource(
                            when {
                                !Compatibility.supportsPlatform() -> R.string.needs_android
                                !supported -> R.string.set_desktop
                                !store.launcherScoped -> R.string.preview_only
                                else -> R.string.confirm_launcher
                            }
                        ),
                        color = c.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                    )
            }
        }
    }
}
