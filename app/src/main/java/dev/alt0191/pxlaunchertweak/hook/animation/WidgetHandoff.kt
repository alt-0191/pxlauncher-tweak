package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.RectF
import android.os.Looper
import android.util.Size
import android.view.Choreographer
import android.view.View
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.HookCall
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.ref.WeakReference

// Keep the old floating view until the next one takes over.
internal class WidgetHandoff(
    private val hooks: AnimationHooks,
    private val symbols: WidgetSymbols,
) {
    private val floating = symbols.view.type
    private val end = floating.field("mEndRunnable")
    private val initialRadius = floating.method("getInitialCornerRadius")
    private var contour: WidgetCorners? = null
    private val update =
        floating.method(
            "update",
            RectF::class.java,
            Float::class.java,
            Float::class.java,
            Float::class.java,
            Float::class.java,
        )
    private val originalUpdate by lazy { hooks.runtime.originalInvoker(update) }
    private var held: Slot? = null
    private var receiver = WeakReference<View>(null)
    private var incoming: WidgetBlend? = null

    private inner class Slot(val view: View, val task: Int, val cleanup: Runnable) : Runnable {
        var sampled = 0L
        val bounds = RectF()
        var opacity = 0f
        var appAlpha = 0f
        var foreground = 0f
        var fallback = 0f
        var corners = 0f
        var blend: WidgetBlend? = null
        var dragging = false
        val watchdog = Runnable {
            if (held === this) hooks.guard(hooks.widgetGate) { release("deadline") }
        }

        override fun run() {
            val now = System.nanoTime()
            if (
                !hooks.widgetGate.ready() ||
                    Looper.myLooper() != Looper.getMainLooper() ||
                    !view.isAttachedToWindow ||
                    task != hooks.widgetTask ||
                    now - hooks.touchStart !in 0..185_000_000L ||
                    now - sampled !in 0..145_000_000L ||
                    appAlpha >= .995f ||
                    opacity <= .005f ||
                    held != null ||
                    !hooks.main.postDelayed(watchdog, 320L)
            ) {
                cleanup.run()
                return
            }
            blend = WidgetBlend(now, foreground, fallback, corners)
            held = this
            hooks.guard(hooks.widgetGate) {
                val path = hooks.motion.returnWidget(task, now)
                val clock = Choreographer.getInstance()
                clock.postFrameCallback(
                    object : Choreographer.FrameCallback {
                        override fun doFrame(time: Long) {
                            if (held !== this@Slot || dragging) return
                            hooks.guard(hooks.widgetGate) {
                                if (!view.isAttachedToWindow) {
                                    release("detached")
                                    return@guard
                                }
                                draw(this@Slot, path?.at(time), time)
                                if (time - now < 200_000_000L) clock.postFrameCallback(this)
                            }
                        }
                    }
                )
            }
            if (FrameLog.enabled)
                FrameLog.write(
                    "widget hold task=$task bounds=$bounds alpha=$opacity fg=$foreground"
                )
        }
    }

    fun install() {
        val obtain =
            floating.method(
                "getFloatingWidgetView",
                hooks.loader.loadClass(LAUNCHER + "uioverrides.QuickstepLauncher"),
                symbols.original.type,
                RectF::class.java,
                Size::class.java,
                Float::class.java,
                Boolean::class.java,
                Int::class.java,
            )
        hooks.bind(
            obtain,
            before = { p ->
                receiver.clear()
                contour = null
                incoming = null
                val slot = held ?: return@bind
                if (p[1] === symbols.original.get(slot.view)) incoming = slot.blend
                release("new view")
            },
            after = { p ->
                val view = p.result as? View ?: return@bind
                receiver = WeakReference(view)
                contour = WidgetCorners(initialRadius.invoke(view) as Float, p[4] as Float)
            },
        )
    }

    fun capture(call: HookCall, task: Int, taskAlpha: Float) {
        val view = call.thisObject as View
        val callback = end.get(view) as? Runnable ?: return
        val slot = callback as? Slot ?: Slot(view, task, callback).also { end.set(view, it) }
        slot.sampled = System.nanoTime()
        slot.bounds.set(call[0] as RectF)
        slot.opacity = call[1] as Float
        slot.appAlpha = taskAlpha
        slot.foreground = call[2] as Float
        slot.fallback = call[3] as Float
        slot.corners = call[4] as Float
    }

    fun drag(task: Int, pose: Pose, now: Long) {
        val slot = held ?: return
        if (slot.task != task || !slot.view.isAttachedToWindow) {
            release("owner")
            return
        }
        if (pose.alpha >= .999f && slot.dragging && slot.blend?.fraction(now) == 1f) {
            release("opaque")
            return
        }
        slot.dragging = true
        draw(slot, pose, now)
    }

    private fun draw(slot: Slot, pose: Pose?, now: Long) {
        val blend = slot.blend ?: return
        val t = blend.fraction(now)
        val taskAlpha = pose?.alpha ?: slot.appAlpha
        val opacity = blend.layerOpacity(slot.opacity, taskAlpha)
        if (pose != null)
            slot.bounds.set(
                pose.x - pose.w / 2,
                pose.y - pose.h / 2,
                pose.x + pose.w / 2,
                pose.y + pose.h / 2,
            )
        // Bypass the launch hook for synthetic updates.
        val corner =
            if (pose == null) slot.corners
            else contour?.progress(pose.radius, slot.corners) ?: slot.corners
        originalUpdate.invoke(
            slot.view,
            slot.bounds,
            opacity,
            blend.foreground(t, 1f - taskAlpha),
            blend.fallback(t, 1f),
            corner,
        )
        if (FrameLog.enabled)
            FrameLog.write(
                "widget frame task=${slot.task} drag=${slot.dragging} h=${slot.bounds.height()} opacity=$opacity t=$t"
            )
    }

    fun close(call: HookCall) {
        val blend = incoming ?: return
        if (receiver.get() !== call.thisObject) return
        val t = blend.fraction(System.nanoTime())
        if (t >= 1f) {
            incoming = null
            return
        }
        call[2] = blend.foreground(t, call[2] as Float)
        call[3] = blend.fallback(t, call[3] as Float)
        call[4] = blend.corners(t, call[4] as Float)
    }

    fun matchRadius(call: HookCall, pose: Pose) {
        if (receiver.get() !== call.thisObject) return
        val span = contour ?: return
        call[4] = span.progress(pose.radius, call[4] as Float)
    }

    fun release(reason: String) {
        val slot = held ?: return
        held = null
        hooks.main.removeCallbacks(slot.watchdog)
        slot.cleanup.run()
        if (FrameLog.enabled) FrameLog.write("widget release task=${slot.task} reason=$reason")
    }
}
