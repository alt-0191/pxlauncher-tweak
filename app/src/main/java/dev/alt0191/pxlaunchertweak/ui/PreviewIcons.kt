package dev.alt0191.pxlaunchertweak.ui

import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.hook.icons.IconEngine
import dev.alt0191.pxlaunchertweak.hook.icons.UserApps
import dev.alt0191.pxlaunchertweak.prefs.Algorithm
import dev.alt0191.pxlaunchertweak.prefs.Options
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal data class AppEntry(
    val info: ActivityInfo,
    val label: String,
    val selfAdapted: Boolean,
    val source: String = "",
) {
    val pkg: String
        get() = info.packageName

    val algorithmAdapted: Boolean
        get() = !selfAdapted
}

internal fun Modifier.label(value: String) = semantics { contentDescription = value }

@Composable
internal fun SampleStrip(
    apps: List<AppEntry>?,
    draft: Options,
    onPreview: () -> Unit,
) {
    val present = apps.orEmpty()
    val selected =
        present.filter { it.algorithmAdapted && draft.selection.includes(it.pkg) }
    val samples =
        selected
            .ifEmpty { present.filter { it.algorithmAdapted } }
            .ifEmpty { present }
            .take(5)
    if (samples.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val slots = ((maxWidth - 82.dp) / 42.dp).toInt().coerceIn(2, 5)
        Row(
            Modifier.padding(top = 14.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .clickable(onClickLabel = stringResource(R.string.preview)) { onPreview() }
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (app in samples.take(slots)) key(app.pkg) {
                LocalIcon(
                    app,
                    draft.algorithm,
                    37.dp,
                    inverted = draft.inverts(app.pkg),
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                stringResource(R.string.preview),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(2.dp))
            Glyph(Symbol.NEXT, MaterialTheme.colorScheme.primary, Modifier.size(17.dp))
        }
    }
}

internal object PreviewIcons {
    private data class Key(
        val pkg: String,
        val activity: String,
        val source: String,
        val selfAdapted: Boolean,
        val mode: Algorithm?,
        val paper: Int,
        val ink: Int,
        val size: Int,
        val inverted: Boolean,
    )

    private val cache =
        object : LruCache<Key, Bitmap>(6 * 1024 * 1024) {
            override fun sizeOf(key: Key, value: Bitmap) = value.allocationByteCount.coerceAtLeast(1)
        }

    fun entries(context: Context): List<AppEntry> {
        val pm = context.packageManager
        return UserApps.read(context)
            .values
            .asSequence()
            .distinctBy { it.packageName }
            .mapNotNull { info ->
                runCatching {
                        val selfAdapted = IconEngine.hasMonochrome(info.loadUnbadgedIcon(pm))
                        AppEntry(
                            info,
                            info.loadLabel(pm).toString(),
                            selfAdapted,
                            info.applicationInfo?.sourceDir.orEmpty(),
                        )
                    }
                    .getOrNull()
            }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    fun load(
        context: Context,
        entry: AppEntry,
        mode: Algorithm?,
        paper: Int,
        ink: Int,
        n: Int,
        dark: Boolean,
        inverted: Boolean,
    ): Bitmap? {
        val useInverted = dark && inverted
        val key =
            Key(
                entry.pkg,
                entry.info.name,
                entry.source,
                entry.selfAdapted,
                mode,
                if (mode == null) 0 else paper,
                if (mode == null) 0 else ink,
                n,
                useInverted,
            )
        cache.get(key)?.let { return it }
        return runCatching {
                val icon = entry.info.loadUnbadgedIcon(context.packageManager).mutate()
                val image = createBitmap(n, n, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(image)
                when {
                    mode == null -> drawOriginal(icon, canvas, n)
                    entry.selfAdapted && icon is AdaptiveIconDrawable && icon.monochrome != null ->
                        drawMonochrome(icon, canvas, n, paper, ink)
                    else -> {
                        val mask =
                            if (useInverted) IconEngine.solveInverted(icon, mode, n)
                            else IconEngine.solve(icon, mode, n)
                        if (mask == null) drawOriginal(icon, canvas, n)
                        else {
                            canvas.drawColor(paper)
                            canvas.drawBitmap(
                                mask,
                                0f,
                                0f,
                                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                                    color = ink
                                },
                            )
                        }
                    }
                }
                image
            }
            .getOrNull()
            ?.also { cache.put(key, it) }
    }

    private fun drawOriginal(icon: Drawable, canvas: Canvas, n: Int) {
        icon.setBounds(0, 0, n, n)
        icon.draw(canvas)
    }

    private fun drawMonochrome(
        icon: AdaptiveIconDrawable,
        canvas: Canvas,
        n: Int,
        paper: Int,
        ink: Int,
    ) {
        val mono = icon.monochrome?.mutate() ?: return
        val mask = createBitmap(n, n, Bitmap.Config.ALPHA_8)
        val inset = InsetDrawable(mono, -AdaptiveIconDrawable.getExtraInsetFraction())
        inset.setBounds(0, 0, n, n)
        inset.draw(Canvas(mask))
        canvas.drawColor(paper)
        canvas.drawBitmap(
            mask,
            0f,
            0f,
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = ink },
        )
    }
}

@Composable
internal fun LocalIcon(
    app: AppEntry,
    mode: Algorithm?,
    diameter: Dp,
    darkOverride: Boolean? = null,
    inverted: Boolean = false,
) {
    val context = LocalContext.current
    val dark = darkOverride ?: isSystemInDarkTheme()
    // Pixel Launcher uses accent1_100/accent1_700 in light and accent2_800/accent1_200 in dark.
    val paper =
        colorResource(
                if (dark) android.R.color.system_accent2_800
                else android.R.color.system_accent1_100
            )
            .toArgb()
    val ink =
        colorResource(
                if (dark) android.R.color.system_accent1_200
                else android.R.color.system_accent1_700
            )
            .toArgb()
    val pixels = with(LocalDensity.current) { diameter.roundToPx() }
    val size = if (mode == null) pixels else ((pixels + 3) / 4 * 4).coerceIn(168, 512)
    val bitmap by
        produceState<Bitmap?>(null, app, mode, paper, ink, size, dark, inverted) {
            value =
                withContext(Dispatchers.Default) {
                    if (isActive) {
                        PreviewIcons.load(context, app, mode, paper, ink, size, dark, inverted)
                    } else null
                }
        }
    Box(
        Modifier.size(diameter)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
    ) {
        bitmap?.let { Image(it.asImageBitmap(), app.label, Modifier.fillMaxSize()) }
    }
}

@Composable
internal fun AdaptationBadge(selfAdapted: Boolean, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = if (selfAdapted) c.tertiaryContainer else c.secondaryContainer,
    ) {
        Text(
            stringResource(
                if (selfAdapted) R.string.system_adapted else R.string.algorithm_adapted
            ),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
        )
    }
}
