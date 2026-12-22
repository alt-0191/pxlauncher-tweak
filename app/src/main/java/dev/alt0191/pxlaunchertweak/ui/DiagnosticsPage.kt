package dev.alt0191.pxlaunchertweak.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.alt0191.pxlaunchertweak.Desktop
import dev.alt0191.pxlaunchertweak.Diagnostics
import dev.alt0191.pxlaunchertweak.HookGroup
import dev.alt0191.pxlaunchertweak.HookReport
import dev.alt0191.pxlaunchertweak.HookState
import dev.alt0191.pxlaunchertweak.R

private val HookGroup.title
    get() =
        when (this) {
            HookGroup.WINDOW -> R.string.group_window
            HookGroup.WIDGET -> R.string.group_widget
            HookGroup.REOPEN -> R.string.group_reopen
            HookGroup.CONTROLLER -> R.string.group_controller
            HookGroup.RECENTS -> R.string.group_recents
            HookGroup.BRIDGE -> R.string.group_bridge
            HookGroup.BACKDROP -> R.string.group_backdrop
            HookGroup.PROFILE -> R.string.group_profile
            HookGroup.TOUCH -> R.string.group_touch
            HookGroup.FOLDER -> R.string.group_folder
            HookGroup.ICONS -> R.string.group_icons
        }

@Composable
internal fun DiagnosticsPage(
    desktop: Desktop?,
    data: Diagnostics?,
    message: String,
    onRefresh: () -> Unit,
    back: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    var showLog by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        PageHeader(R.string.diagnostics, back) {
            FilledTonalIconButton(onClick = onRefresh) {
                Glyph(
                    Symbol.RELOAD,
                    c.primary,
                    Modifier.size(23.dp).label(stringResource(R.string.refresh)),
                )
            }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            SegmentedButton(
                selected = !showLog,
                onClick = { showLog = false },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) {
                Text(stringResource(R.string.hook_groups))
            }
            SegmentedButton(
                selected = showLog,
                onClick = { showLog = true },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) {
                Text(stringResource(R.string.hook_log))
            }
        }
        if (showLog && data != null && desktop != null) {
            HookLog(desktop, data)
            return@Column
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(5.dp),
            contentPadding = PaddingValues(bottom = 20.dp),
        ) {
            item {
                Surface(shape = RoundedCornerShape(26.dp), color = c.primaryContainer) {
                    Column(
                        Modifier.fillMaxWidth().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (data == null || data.issues > 0) message
                            else
                                pluralStringResource(
                                    R.plurals.report_counts,
                                    data.registered,
                                    data.registered,
                                    data.triggered.size,
                                ),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        desktop?.let {
                            Text(
                                stringResource(
                                    R.string.current_launcher,
                                    it.label,
                                    it.version,
                                    it.pkg,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (data != null)
                            Text(
                                stringResource(R.string.launcher_pid, data.pid),
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                }
                if (showLog && data == null) {
                    Text(
                        stringResource(R.string.no_log),
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                    SelectionContainer {
                        Text(
                            "adb logcat -s PxLauncher:D",
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                    }
                } else
                    Text(
                        stringResource(
                            if (data == null) R.string.diag_wait else R.string.diag_help
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
            }
            if (data != null)
                items(
                    HookGroup.entries.sortedBy {
                        when (data.groups.getValue(it).state) {
                            HookState.FAILED,
                            HookState.FALLBACK -> 0
                            HookState.BLOCKED -> 1
                            HookState.READY -> 2
                            HookState.OFF -> 3
                        }
                    },
                    key = { it.name },
                ) { group ->
                    DiagnosticGroup(group, data.groups.getValue(group), data.triggered)
                }
        }
    }
}

@Composable
private fun HookLog(desktop: Desktop, data: Diagnostics) {
    val context = LocalContext.current
    val title = stringResource(R.string.hook_log)
    val log =
        remember(desktop, data) {
            "${desktop.pkg} v${desktop.version} · pid=${data.pid}\n" +
                data.lines().joinToString("\n")
        }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            stringResource(R.string.log_info),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f).padding(start = 8.dp, end = 12.dp),
        )
        TextButton(
            onClick = {
                context
                    .getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(title, log))
            }
        ) {
            Text(stringResource(R.string.copy_log))
        }
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        SelectionContainer(Modifier.verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text(
                log,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun DiagnosticGroup(group: HookGroup, info: HookReport, triggered: Set<String>) {
    val c = MaterialTheme.colorScheme
    val trouble = info.state == HookState.FAILED || info.state == HookState.FALLBACK
    val color =
        when {
            trouble -> c.error
            info.state == HookState.READY -> c.primary
            else -> c.onSurfaceVariant
        }
    var expanded by rememberSaveable(info.state) { mutableStateOf(trouble) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (trouble) c.errorContainer else c.surfaceContainerLowest,
    ) {
        Column {
            Surface(
                onClick = { expanded = !expanded },
                color = if (trouble) c.errorContainer else c.surfaceContainerLowest,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        stringResource(group.title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    val hitCount = info.methods.count { it in triggered }
                    Text(
                        when (info.state) {
                            HookState.READY ->
                                pluralStringResource(
                                    R.plurals.hit_count,
                                    hitCount,
                                    hitCount,
                                    info.methods.size,
                                )
                            HookState.FAILED -> stringResource(R.string.state_failed)
                            HookState.OFF -> stringResource(R.string.hook_off)
                            HookState.BLOCKED -> stringResource(R.string.state_blocked)
                            HookState.FALLBACK -> stringResource(R.string.state_fallback)
                        },
                        color = color,
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Glyph(
                        Symbol.BACK,
                        c.onSurfaceVariant,
                        Modifier.size(18.dp).rotate(if (expanded) 90f else -90f),
                    )
                }
            }
            if (expanded)
                SelectionContainer {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        HorizontalDivider(color = c.outlineVariant)
                        if (info.state == HookState.OFF || info.state == HookState.BLOCKED) {
                            Text(
                                stringResource(
                                    when {
                                        info.state == HookState.OFF -> R.string.off_reason
                                        group == HookGroup.CONTROLLER -> R.string.controller_blocked
                                        else -> R.string.blocked_reason
                                    }
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = c.onSurfaceVariant,
                            )
                        }
                        info.error?.let {
                            Text(it, color = c.error, style = MaterialTheme.typography.bodySmall)
                        }
                        if (info.rolledBack > 0)
                            Text(
                                stringResource(R.string.diag_rollback, info.rolledBack),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        for (signature in info.methods) {
                            val hit = signature in triggered
                            Column {
                                Text(
                                    stringResource(
                                        if (hit) R.string.triggered else R.string.registered
                                    ),
                                    color = if (hit) c.primary else c.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    signature,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
        }
    }
}
