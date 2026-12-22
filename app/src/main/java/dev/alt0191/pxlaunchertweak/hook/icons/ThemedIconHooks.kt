package dev.alt0191.pxlaunchertweak.hook.icons

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Process
import android.util.Log
import android.util.LruCache
import dev.alt0191.pxlaunchertweak.HookGroup
import dev.alt0191.pxlaunchertweak.LauncherStatus
import dev.alt0191.pxlaunchertweak.Target.TAG
import dev.alt0191.pxlaunchertweak.hook.HookRuntime
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method
import dev.alt0191.pxlaunchertweak.prefs.Options
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal class ThemedIconHooks(
    private val context: Context,
    private val options: Options,
    private val status: LauncherStatus,
) {
    private val loader = context.classLoader
    private val prefix = "com.android.launcher3.icons."
    private val controller = loader.loadClass(prefix + "mono.MonoIconThemeController")
    private val mono = loader.loadClass(prefix + "mono.MonoThemedBitmap")
    private val hint = loader.loadClass(prefix + "SourceHint")
    private val info = loader.loadClass(prefix + "BitmapInfo")
    private val key = hint.field("key")
    private val component = key.type.field("componentName")
    private val user = key.type.field("user")
    private val delta = mono.field("luminanceDelta")
    private val bitmap = mono.field("mono")
    private val colors = mono.field("colorProvider")
    private val constructor =
        mono.getDeclaredConstructor(Bitmap::class.java, colors.type, delta.type)
    private val serialize = mono.method("serialize")
    private val factory = loader.loadClass(prefix + "BaseIconFactory")
    private val create =
        controller.method(
            "createThemedBitmap",
            AdaptiveIconDrawable::class.java,
            info,
            factory,
            hint,
        )
    // Android 17 AOSP passes BaseIconFactory to decode(); Pixel Launcher 907 omits it.
    private val decode =
        try {
            controller.method("decode", ByteArray::class.java, info, factory, hint)
        } catch (_: NoSuchMethodException) {
            controller.method("decode", ByteArray::class.java, info, hint)
        }
    private val originals = WeakHashMap<Any, ByteArray>()
    private val reported = AtomicBoolean()

    private class Solved(val input: ByteArray, val light: Bitmap, val inverted: Bitmap)

    private val cache =
        object : LruCache<ComponentName, Solved>(6 * 1024 * 1024) {
            override fun sizeOf(key: ComponentName, value: Solved) =
                value.input.size +
                    value.light.allocationByteCount +
                    if (value.inverted !== value.light) value.inverted.allocationByteCount else 0
        }
    private var catalog: Map<ComponentName, ActivityInfo>? = null

    @Synchronized
    private fun lookup(name: ComponentName): ActivityInfo? =
        (catalog ?: UserApps.read(context).also { catalog = it })[name]

    fun install(runtime: HookRuntime) {
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
        // Keep original bytes for serialize().
        runtime.hook(serialize) { chain ->
            synchronized(originals) { originals[chain.thisObject] }?.clone() ?: chain.proceed()
        }
        for (method in listOf(create, decode)) {
            runtime.hook(method) { chain ->
                val original = chain.proceed()
                if (!mono.isInstance(original)) return@hook original
                try {
                    val input = chain.args[0]
                    if (input is AdaptiveIconDrawable && IconEngine.hasMonochrome(input))
                        return@hook original
                    val source = chain.args.lastOrNull() ?: return@hook original
                    val sourceKey = key.get(source) ?: return@hook original
                    if (user.get(sourceKey) != Process.myUserHandle()) return@hook original
                    val name = component.get(sourceKey) as? ComponentName ?: return@hook original
                    if (!options.selection.includes(name.packageName)) return@hook original
                    val invert = options.inverts(name.packageName)
                    val luminance = delta.get(original) ?: return@hook original
                    val entry = lookup(name) ?: return@hook original
                    val stockMask = bitmap.get(original) as Bitmap
                    if (stockMask.width != stockMask.height || stockMask.width !in 48..512)
                        return@hook original
                    val bytes = input as? ByteArray ?: (serialize.invoke(original) as ByteArray)
                    if (bytes.size != stockMask.width * stockMask.width + 8) return@hook original
                    val solved =
                        cache.get(name)?.takeIf {
                            it.light.density == stockMask.density &&
                                it.input.contentEquals(bytes)
                        }
                            ?: run {
                                // Launcher may have already wrapped a legacy icon as adaptive.
                                val drawable =
                                    entry.loadUnbadgedIcon(context.packageManager).mutate()
                                val fixed =
                                    if (invert)
                                        IconEngine.solveMasks(
                                            drawable,
                                            options.algorithm,
                                            stockMask.width,
                                        ) ?: return@hook original
                                    else
                                        IconEngine.solve(
                                            drawable,
                                            options.algorithm,
                                            stockMask.width,
                                        )?.let { IconEngine.Masks(it, it) }
                                            ?: return@hook original
                                fixed.light.density = stockMask.density
                                if (fixed.inverted !== fixed.light)
                                    fixed.inverted.density = stockMask.density
                                Solved(bytes.clone(), fixed.light, fixed.inverted).also {
                                    synchronized(this@ThemedIconHooks) {
                                        if (catalog?.get(name) === entry) cache.put(name, it)
                                    }
                                }
                            }
                    val provider = colors.get(original) ?: return@hook original
                    val dark =
                        context.resources.configuration.uiMode and
                            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                    val mask =
                        if (dark && invert) solved.inverted else solved.light
                    // An inverted mask no longer has the stock mask's polarity metadata.
                    val polarity = if (dark && invert) null else luminance
                    val replacement = constructor.newInstance(mask, provider, polarity)
                    synchronized(originals) { originals[replacement] = solved.input }
                    replacement
                } catch (e: Exception) {
                    if (reported.compareAndSet(false, true)) {
                        status.failed(HookGroup.ICONS, e)
                        Log.w(TAG, "Using stock themed icon", e)
                    }
                    original
                }
            }
        }
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(c: Context, intent: Intent) {
                    synchronized(this@ThemedIconHooks) {
                        catalog = null
                        cache.evictAll()
                    }
                }
            },
            filter,
            Context.RECEIVER_NOT_EXPORTED,
        )
    }
}
