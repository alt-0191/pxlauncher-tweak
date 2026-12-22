package dev.alt0191.pxlaunchertweak.hook.animation

import android.util.Log
import android.view.SurfaceControl
import dev.alt0191.pxlaunchertweak.Target.TAG
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.method

// Hidden transition values from Android 17's shell contract.
private const val TRANSITION_TYPE_TO_HOME = 1021
private const val FLAG_BACKDROP = 2

internal fun AnimationHooks.installBridge() {
    val info = loader.loadClass("android.window.TransitionInfo")
    val changes = info.method("getChanges")
    val type = info.method("getType")
    val change = loader.loadClass("android.window.TransitionInfo\$Change")
    val readTask = change.method("getTaskInfo")
    val readFlags = change.method("getFlags")
    val readLeash = change.method("getLeash")
    val binder = android.os.IBinder::class.java
    val tx = SurfaceControl.Transaction::class.java
    val finished = loader.loadClass("android.window.IRemoteTransitionFinishedCallback")
    val container = loader.loadClass("android.window.WindowContainerTransaction")
    val remote =
        callbacks.find("com.android.systemui.animation.RemoteAnimationRunnerCompat", "merge") { c ->
            c.method("mergeAnimation", binder, info, tx, binder, finished).returnType == Void.TYPE
        }
    val action =
        callbacks.find(remote.name, "finish", synthetic = true) { c ->
            c.capture("transition", info)
            c.capture("callback", finished)
            c.method("run").returnType == Void.TYPE
        }
    val original = action.capture("transition", info)
    val callback = action.capture("callback", finished)
    val proxy =
        callbacks.find(
            "com.android.systemui.animation.RemoteTransitionPickerDelegate\$startAnimation\$delegatingCallback",
            "callback",
        ) { c ->
            finished.isAssignableFrom(c) &&
                c.method("onTransitionFinished", container, tx).returnType == Void.TYPE
        }
    val homeFrame = ThreadLocal<HomeFrame>()
    val populate = runCatching {
        HomeFrame.Api(info, changes, readTask, readLeash)
    }
        .onFailure { Log.w(TAG, "Home frame unavailable", it) }
        .getOrNull()
    bind(
        proxy.method("onTransitionFinished", container, tx),
        before = { p ->
            val link = handover.get() ?: return@bind
            if (p.thisObject !== link.callback) return@bind
            val end = p[1] as? SurfaceControl.Transaction ?: return@bind
            val frame = homeFrame.get()?.takeIf { it.task == link.id }
            if (frame != null) {
                link.apply.merge(frame.attach)
                frame.detach(link.restore)
            }
            val restore = AnimationHooks.Restore(link.restore, frame)
            if (restores.putIfAbsent(link.id, restore) != null) return@bind
            frame?.transferred = true
            link.merged = true
            main.postDelayed(
                {
                    if (restores.remove(link.id, restore)) {
                        guard(bridge) { restore.use { it.tx.apply() } }
                        Log.w(TAG, "restore timeout")
                    }
                },
                150,
            )
            end.merge(link.apply)
            motion.primed(link.id, link.pose, System.nanoTime())
            if (FrameLog.enabled) FrameLog.write("bridge finish")
        },
    )
    bind(
        remote.method("mergeAnimation", binder, info, tx, binder, callback.type),
        before = { p ->
            if (type.invoke(p[1]) == TRANSITION_TYPE_TO_HOME) {
                inMerge.set(true)
                if (populate != null && System.nanoTime() - touchStart in 0L..150_000_000L) {
                    runCatching {
                        populate.prepare(p[1] ?: return@bind, motion, launcherTask, host)
                    }
                        .onSuccess { it?.let(homeFrame::set) }
                        .onFailure { Log.w(TAG, "Home frame unavailable", it) }
                }
            }
        },
        after = {
            inMerge.remove()
            homeFrame.get()?.close()
            homeFrame.remove()
        },
    )
    bind(
        action.method("run"),
        before = { p ->
            val run = p.thisObject
            val now = System.nanoTime()
            val merged = inMerge.get() == true
            val recentTouch = now - touchStart in 0L..150_000_000L
            if (!merged && !recentTouch) return@bind
            val cb = callback.get(run) ?: return@bind
            if (!proxy.isInstance(cb)) return@bind
            val list = changes.invoke(original.get(run)) as List<*>
            for (item in list) {
                val task =
                    readTask.invoke(item) as? android.app.ActivityManager.RunningTaskInfo
                        ?: continue
                val pose = motion.opening(task.taskId, System.nanoTime())
                if (pose == null) continue
                val screen = openScreen ?: continue
                val leash = readLeash.invoke(item) as? SurfaceControl ?: continue
                if (!leash.isValid) continue
                val keep = SurfaceControl.Transaction()
                val reset = SurfaceControl.Transaction()
                try {
                    val change = transform(pose, screen)
                    place(keep, leash, change)
                    val app = homeFrame.get()?.takeIf { it.task == task.taskId }?.app
                    if (app != null) {
                        // Hide the source at 1/256 so the mirror isn't culled.
                        val tiny = 1f / 256f
                        keep
                            .setScale(leash, tiny, tiny)
                            .setPosition(leash, 0f, 0f)
                            .setAlpha(leash, 1f)
                        place(keep, app, change)
                    } else if (pose.alpha <= .01f) keep.setScale(leash, 0f, 0f)
                    for (other in list) {
                        val bg =
                            readTask.invoke(other) as? android.app.ActivityManager.RunningTaskInfo
                        if (
                            bg?.baseActivity?.packageName != host &&
                                (readFlags.invoke(other) as Int) and FLAG_BACKDROP == 0
                        )
                            continue
                        val backdrop = readLeash.invoke(other) as? SurfaceControl ?: continue
                        if (backdrop.isValid)
                            keep.setVisibility(backdrop, true).setAlpha(backdrop, 1f)
                    }
                    reset
                        .setPosition(leash, 0f, 0f)
                        .setScale(leash, 1f, 1f)
                        .setCrop(leash, null)
                        .setAlpha(leash, 1f)
                    corner.invoke(reset, leash, 0f)
                    handover.set(AnimationHooks.Bridge(task.taskId, pose, keep, reset, cb))
                } catch (e: Throwable) {
                    keep.close()
                    reset.close()
                    throw e
                }
                break
            }
        },
        after = {
            handover.get()?.let { link ->
                handover.remove()
                link.apply.close()
                if (!link.merged) link.restore.close()
            }
        },
    )
}
