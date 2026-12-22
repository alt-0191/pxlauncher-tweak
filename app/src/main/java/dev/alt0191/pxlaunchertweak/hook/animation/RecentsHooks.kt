package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.Rect
import android.os.Looper
import android.view.SurfaceControl
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.ref.WeakReference

private fun AnimationHooks.canHold(live: AnimationHooks.Reversal) =
    !live.resuming &&
        controller.get(live.handler) === live.control &&
        !reversal.cancelled.getBoolean(live.handler) &&
        !reversal.finishRequested.getBoolean(live.control)

internal fun AnimationHooks.installReversal() {
    bind(reversal.inputMethod, before = { p -> onProxy(p) })
    bind(
        reversal.finishHome,
        before = { p ->
            if (active?.control === p.thisObject) p[0] = false
        },
    )
    bind(
        reversal.resume,
        before = { p ->
            val live = active ?: return@bind
            if (
                live.handler === p.thisObject &&
                    canHold(live) &&
                    live.timeline.canDefer(System.nanoTime(), touchStart, false, false, false)
            )
                p.result = null
        },
    )
}

// Quickstep can finish the controller without calling resumeLastTask().
internal fun AnimationHooks.installController() {
    val bool = Boolean::class.java
    val finish =
        controller.type.method(
            "finishController",
            bool,
            Runnable::class.java,
            bool,
            bool,
            loader.loadClass(QS + "util.ActiveGestureLog\$CompoundString"),
        )
    bind(
        finish,
        before = { p ->
            val live = active ?: return@bind
            if (
                live.control !== p.thisObject ||
                    live.resuming ||
                    Looper.myLooper() !== Looper.getMainLooper()
            )
                return@bind
            val now = System.nanoTime()
            val forced = p[3] == true
            if (
                canHold(live) &&
                    live.timeline.canDefer(
                        now,
                        touchStart,
                        p[0] == true,
                        forced,
                        p[1] != null || p[2] == true,
                    )
            ) {
                if (live.deferredFinish == null) {
                    val reason = p[4]
                    live.deferredFinish = {
                        runtime.original(finish, live.control, false, null, false, false, reason)
                    }
                    stats.mark(live.timeline, "deferred_finish")
                }
                p.result = null
            } else {
                releaseReversal(live, now, if (forced) "forced_handoff" else "controller_finish")
            }
        },
    )
}

internal fun AnimationHooks.installPriming() {
    val info = loader.loadClass("android.window.TransitionInfo")
    val changes = info.method("getChanges")
    val changeType = loader.loadClass("android.window.TransitionInfo\$Change")
    val getTask = changeType.method("getTaskInfo")
    val getLeash = changeType.method("getLeash")
    val array = java.lang.reflect.Array.newInstance(target, 0).javaClass
    bind(
        loader
            .loadClass(QS + "RecentsAnimationCallbacks")
            .method(
                "onAnimationStart",
                loader.loadClass(
                    "com.android.systemui.shared.system.RecentsAnimationControllerCompat"
                ),
                array,
                array,
                Rect::class.java,
                android.os.Bundle::class.java,
                info,
            ),
        before = { p ->
            val apps = p[1] as Array<*>
            for (app in apps) {
                val id = targetId.getInt(app)
                val leash = targetLeash.get(app) as? SurfaceControl ?: continue
                val size = targetBounds.get(app) as? Rect ?: continue
                if (!leash.isValid || size.isEmpty || size.width() >= size.height()) continue
                val pose =
                    active
                        ?.takeIf { it.path.task == id }
                        ?.let { it.timeline.submitted ?: it.path.origin }
                        ?: motion.opening(id, System.nanoTime())
                        ?: continue
                val change = transform(pose, size)
                SurfaceControl.Transaction().use { tx ->
                    place(tx, leash, change)
                    val all = p[5]?.let { changes.invoke(it) as? List<*> }
                    val home = all?.firstOrNull {
                        val task =
                            getTask.invoke(it) as? android.app.ActivityManager.RunningTaskInfo
                        task != null &&
                            (task.taskId == launcherTask || task.baseActivity?.packageName == host)
                    }
                    val rootId =
                        home?.let {
                            (getTask.invoke(it) as android.app.ActivityManager.RunningTaskInfo)
                                .taskId
                        } ?: launcherTask
                    val background =
                        apps
                            .firstOrNull { rootId >= 0 && targetId.getInt(it) == rootId }
                            ?.let { targetLeash.get(it) as? SurfaceControl }
                    val root = home?.let { getLeash.invoke(it) as? SurfaceControl }
                    if (root?.isValid == true) tx.setVisibility(root, true).setAlpha(root, 1f)
                    if (background?.isValid == true)
                        tx.setVisibility(background, true).setAlpha(background, 1f)
                    restores.remove(id).use { restore ->
                        if (restore == null) tx.apply()
                        else {
                            restore.tx.merge(tx)
                            restore.tx.apply()
                        }
                    }
                }
                motion.primed(id, pose, System.nanoTime())
                if (FrameLog.enabled) FrameLog.write("primed Recents")
                break
            }
        },
    )
}

internal fun AnimationHooks.installRecents() {
    val targets = loader.loadClass(QS + "RecentsAnimationTargets")
    val start =
        try {
            swipe.method(
                "onRecentsAnimationStart",
                controller.type,
                targets,
                loader.loadClass("android.window.TransitionInfo"),
            )
        } catch (_: NoSuchMethodException) {
            swipe.method("onRecentsAnimationStart", controller.type, targets)
        }
    bind(
        start,
        before = { p ->
            if (handler.get() === p.thisObject) return@bind
            val now = System.nanoTime()
            motion.beginGesture(now)
            active?.let { releaseReversal(it, now, "gesture", drain = it.control !== p[0]) }
            handler = WeakReference(p.thisObject)
            runner.clear()
            lastSimulator.clear()
            settling = null
        },
    )
}
