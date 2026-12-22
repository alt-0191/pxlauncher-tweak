package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.RectF
import android.os.Looper
import android.view.Choreographer
import android.view.MotionEvent
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.HookCall
import java.lang.ref.WeakReference

internal fun AnimationHooks.replay(tap: AnimationHooks.Tap) {
    if (pending !== tap) return
    pending = null
    try {
        runtime.original(reversal.inputMethod, tap.proxy, tap.down)
    } finally {
        tap.down.recycle()
    }
}

internal fun AnimationHooks.onProxy(p: HookCall) {
    if (Looper.myLooper() !== Looper.getMainLooper()) return
    val ev = p[0] as MotionEvent
    val tap = pending
    if (tap != null) {
        if (
            p.thisObject !== tap.proxy ||
                !tap.area.contains(ev.x, ev.y) ||
                (ev.actionMasked != MotionEvent.ACTION_MOVE &&
                    ev.actionMasked != MotionEvent.ACTION_UP) ||
                ev.eventTime - tap.down.eventTime > 165
        ) {
            replay(tap)
            return
        }
        if (ev.actionMasked == MotionEvent.ACTION_MOVE) {
            p.result = true
            return
        }
        if (!reverse(tap)) {
            replay(tap)
            return
        }
        pending = null
        tap.down.recycle()
        p.result = true
        return
    }
    if (ev.actionMasked != MotionEvent.ACTION_DOWN || active != null) return
    val h = handler.get() ?: return
    val owner = runner.get() ?: return
    val c = controller.get(h) ?: return
    if (
        reversal.inputProxy.get(h) !== p.thisObject ||
            reversal.cancelled.getBoolean(h) ||
            reversal.finishRequested.getBoolean(c)
    )
        return
    val f = factory.get(owner)
    var widgetHit = false
    var targetWidth = 0f
    val area =
        when {
            iconFactory.isInstance(f) -> RectF(destination.invoke(f) as RectF)
            widgetFactory(f) && homeTask == widgetTask -> {
                widgetHit = true
                val hit = RectF(checkNotNull(widget).destination.invoke(f) as RectF)
                targetWidth = hit.width()
                if (!hit.intersect(widgetPoint ?: return)) return
                hit
            }
            else -> return
        }
    val tileWidth = if (widgetHit) targetWidth else area.width()
    if (!area.contains(ev.x, ev.y) || !motion.canReverse(owner, homeTask, System.nanoTime())) return
    val candidate = AnimationHooks.Tap(p.thisObject, MotionEvent.obtain(ev), area, owner, tileWidth)
    pending = candidate
    main.postDelayed({ guard { replay(candidate) } }, 170)
    p.result = true
}

internal fun AnimationHooks.releaseReversal(
    live: AnimationHooks.Reversal,
    now: Long,
    reason: String,
    drain: Boolean = false,
) {
    if (live !== active) return
    active = null
    live.stop?.invoke()
    live.stop = null
    if (live.timeline.submitted == live.path.screen) {
        motion.complete(live.path)
        backdrop?.takeIf { it.task == live.path.task && it.stage == Phase.OPEN }?.close()
    } else motion.interrupt(live.timeline, now)
    stats.finish(live.timeline, now, reason)
    val finish = live.deferredFinish
    live.deferredFinish = null
    if (drain && finish != null && !reversal.finishRequested.getBoolean(live.control)) finish()
}

internal fun AnimationHooks.reverse(tap: AnimationHooks.Tap): Boolean {
    val h = handler.get() ?: return false
    val c = controller.get(h) ?: return false
    if (
        runner.get() !== tap.owner ||
            !motion.owns(tap.owner) ||
            reversal.cancelled.getBoolean(h) ||
            reversal.finishRequested.getBoolean(c)
    )
        return false
    val scale = android.animation.ValueAnimator.getDurationScale()
    if (scale <= 0f) return false
    val widget = widgetFactory(factory.get(tap.owner))
    val path =
        motion.reverseTap(tap.owner, homeTask, System.nanoTime(), scale, widget, tap.tileWidth)
            ?: return false
    val animation = AnimationHooks.Reversal(path, tap.owner, h, c)
    active = animation
    stats.start(animation.timeline, "REOPEN", path.start)
    reversal.setEndTarget.invoke(gesture.get(h), reversal.lastTask, false)
    if (active !== animation) return true
    reversal.finishHome.invoke(c, false)
    if (active !== animation) return true
    if (FrameLog.enabled) FrameLog.write("handoff HOME -> LIVE")
    if (FrameLog.enabled)
        FrameLog.write(
            "live widget=$widget origin=${path.origin.w}x${path.origin.h} " +
                "duration=${path.duration/1_000_000} progress=${path.playbackFraction(path.start)}"
        )
    val choreographer = Choreographer.getInstance()
    val frame =
        object : Choreographer.FrameCallback, Runnable {
            // Release deferred resume even if vsync stops.
            override fun run() {
                if (active !== animation) return
                val now = System.nanoTime()
                val left = animation.timeline.deadline - now
                if (left > 0L) {
                    main.postDelayed(this, left / 1_000_000L + 1)
                    return
                }
                choreographer.removeFrameCallback(this)
                doFrame(now)
                if (active === animation) {
                    val remaining = animation.timeline.deadline - System.nanoTime()
                    main.postDelayed(this, maxOf(1L, remaining / 1_000_000L + 1))
                }
            }

            override fun doFrame(time: Long) {
                if (active !== animation) return
                guard {
                    if (
                        controller.get(h) !== c ||
                            reversal.cancelled.getBoolean(h) ||
                            reversal.finishRequested.getBoolean(c)
                    ) {
                        releaseReversal(
                            animation,
                            System.nanoTime(),
                            "controller_lost",
                            drain = true,
                        )
                        if (FrameLog.enabled)
                            FrameLog.write(
                                "live controller ended width=${animation.timeline.submitted?.w}"
                            )
                        return@guard
                    }
                    val timeline = animation.timeline
                    val frameTime = timeline.beginFrame(time)
                    if (timeline.running(frameTime)) {
                        drawLive(animation, frameTime)
                        if (active === animation) choreographer.postFrameCallback(this)
                    } else {
                        animation.stop?.invoke()
                        animation.stop = null
                        animation.resuming = true
                        val reason = if (timeline.ready(time)) "fullscreen" else "timeout"
                        if (FrameLog.enabled)
                            FrameLog.write(
                                "resume live task reason=$reason width=${timeline.submitted?.w} last=${timeline.lastTime}"
                            )
                        stats.finish(timeline, System.nanoTime(), reason)
                        try {
                            if (timeline.submitted == path.screen) {
                                settling =
                                    AnimationHooks.Settling(
                                        path,
                                        WeakReference(animation.owner),
                                        lastSimulator,
                                        System.nanoTime() + 55_000_000L,
                                    )
                                motion.complete(path)
                                backdrop
                                    ?.takeIf { it.task == path.task && it.stage == Phase.OPEN }
                                    ?.close()
                            } else motion.interrupt(timeline, System.nanoTime())
                            reversal.finishHome.invoke(c, false)
                            runtime.original(reversal.resume, h)
                        } finally {
                            if (active === animation) active = null
                        }
                    }
                }
            }
        }
    animation.stop = {
        main.removeCallbacks(frame)
        choreographer.removeFrameCallback(frame)
    }
    choreographer.postFrameCallback(frame)
    main.postDelayed(frame, (animation.timeline.deadline - path.start) / 1_000_000L + 1)
    return true
}
