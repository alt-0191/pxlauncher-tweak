package dev.alt0191.pxlaunchertweak.hook.animation

import android.app.ActivityManager.RunningTaskInfo
import android.view.SurfaceControl
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.reflect.Method

// Mirror home and app layers for the recents handoff.
internal class HomeFrame(
    val task: Int,
    private val layer: SurfaceControl,
    val app: SurfaceControl?,
    val attach: SurfaceControl.Transaction,
) : AutoCloseable {
    var transferred = false

    override fun close() {
        attach.close()
        if (!transferred) release()
    }

    fun release() {
        app?.release()
        layer.release()
    }

    fun detach(tx: SurfaceControl.Transaction) {
        tx.setVisibility(layer, false).reparent(layer, null)
        if (app != null) tx.setVisibility(app, false).reparent(app, null)
    }

    class Api(
        info: Class<*>,
        private val changes: Method,
        private val readTask: Method,
        private val readLeash: Method,
    ) {
        private val count = info.method("getRootCount")
        private val root = info.method("getRoot", Int::class.java)
        private val display = root.returnType.method("getDisplayId")
        private val parent = root.returnType.method("getLeash")
        private val mirror =
            SurfaceControl::class.java.method("mirrorSurface", SurfaceControl::class.java)

        fun prepare(info: Any, motion: Motion, launcherTask: Int, host: String): HomeFrame? {
            if (count.invoke(info) != 1) return null
            val container = root.invoke(info, 0)
            if (display.invoke(container) != 0) return null
            val leash = parent.invoke(container) as? SurfaceControl ?: return null
            if (!leash.isValid) return null
            var source: SurfaceControl? = null
            var window: SurfaceControl? = null
            var id = -1
            val now = System.nanoTime()
            for (item in changes.invoke(info) as List<*>) {
                val task = readTask.invoke(item) as? RunningTaskInfo ?: continue
                if (task.taskId == launcherTask || task.baseActivity?.packageName == host) {
                    source = readLeash.invoke(item) as? SurfaceControl
                } else {
                    val pose = motion.opening(task.taskId, now) ?: continue
                    id = task.taskId
                    if (pose.alpha > .01f) window = readLeash.invoke(item) as? SurfaceControl
                }
            }
            if (id < 0 || source?.isValid != true) return null
            val layer = mirror.invoke(null, source) as? SurfaceControl ?: return null
            val tx = SurfaceControl.Transaction()
            var app: SurfaceControl? = null
            try {
                if (!layer.isValid) {
                    layer.release()
                    tx.close()
                    return null
                }
                tx.setVisibility(leash, true)
                tx.reparent(layer, leash).setLayer(layer, 32).setVisibility(layer, true)
                if (window?.isValid == true) {
                    app = mirror.invoke(null, window) as? SurfaceControl
                    if (app?.isValid == true) {
                        tx.reparent(app, leash).setLayer(app, 33).setVisibility(app, true)
                    } else {
                        app?.release()
                        app = null
                    }
                }
                if (FrameLog.enabled) FrameLog.write("live Home layer task=$id app=${app != null}")
                return HomeFrame(id, layer, app, tx)
            } catch (e: Throwable) {
                tx.close()
                app?.release()
                layer.release()
                throw e
            }
        }
    }
}
