package dev.alt0191.pxlaunchertweak.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.alt0191.pxlaunchertweak.R

internal fun rowShape(first: Boolean = false, last: Boolean = false): RoundedCornerShape {
    val top = if (first) 26.dp else 5.dp
    val bottom = if (last) 26.dp else 5.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

@Composable
internal fun Section(title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 22.dp)) {
        Text(
            stringResource(title),
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 16.dp, bottom = 9.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
    }
}

@Composable
internal fun PageHeader(title: Int, back: () -> Unit, action: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = back) {
            Glyph(
                Symbol.BACK,
                LocalContentColor.current,
                Modifier.label(stringResource(R.string.back)),
            )
        }
        Text(
            stringResource(title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
        )
        action()
    }
}

@Composable
internal fun NavigationRow(
    icon: Symbol,
    title: String,
    shape: RoundedCornerShape,
    detail: String? = null,
    value: String? = null,
    external: Boolean = false,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = shape, color = c.surfaceContainerLowest) {
        Row(
            Modifier.fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Glyph(icon, c.primary, Modifier.size(23.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                detail?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.onSurfaceVariant,
                    )
                }
            }
            if (value != null)
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.primary,
                    modifier = Modifier.widthIn(max = 142.dp),
                )
            Glyph(
                if (external) Symbol.EXTERNAL else Symbol.NEXT,
                c.onSurfaceVariant,
                Modifier.size(18.dp),
            )
        }
    }
}
