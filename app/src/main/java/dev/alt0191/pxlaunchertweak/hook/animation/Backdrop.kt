package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.core.view.isGone
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method

// Exclude the drag layer holding the floating icon or widget.
internal class Backdrop(
    private val scene: Scene,
    private val workspace: ViewGroup,
    private val dock: View,
    private val recents: View?,
    val controller: Any,
    private val api: Api,
    private val manager: Any,
    private val failed: (Throwable) -> Unit,
    private val done: (Backdrop) -> Unit,
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    class Api(loader: ClassLoader, launcher: Class<*>, icon: Class<*>) {
        val workspace = launcher.field("mWorkspace")
        val dock = launcher.field("mHotseat")
        val panel = launcher.field("mOverviewPanel")
        val controller =
            loader.loadClass(LAUNCHER + "uioverrides.QuickstepLauncher").field("mDepthController")
        val originalIcon = icon.field("mOriginalIcon")
        private val impl = loader.loadClass(QS + "util.BaseDepthControllerImpl")
        private val qsb = runCatching {
            loader.loadClass(LAUNCHER + "Hotseat").field("mQsb")
        }
            .getOrNull()
        private var searchBase = java.lang.ref.WeakReference<View>(null)
        private var measured: FloatArray? = null

        fun measureSearch(dock: View) {
            val v = qsb?.get(dock) as? View ?: return
            if (!v.isShown || v.alpha < .95f || v.scaleX <= 0f || v.scaleY <= 0f) return
            measured = floatArrayOf(v.scaleX, v.scaleY, v.alpha, v.translationX, v.translationY)
            searchBase = java.lang.ref.WeakReference(v)
        }

        fun search(dock: View): Pair<View, FloatArray>? {
            val v = qsb?.get(dock) as? View ?: return null
            return if (searchBase.get() === v) v to (measured ?: return null) else null
        }

        private val effects = arrayOfNulls<RenderEffect>(25)
        private var density = 0f

        fun effect(index: Int, dpi: Float): RenderEffect? {
            if (index == 0) return null
            if (density != dpi) {
                density = dpi
                effects.fill(null)
            }
            return effects[index]
                ?: run {
                    val radius = index * dpi * .55f
                    RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL).also {
                        effects[index] = it
                    }
                }
        }

        val setDepth = impl.method("setDepth", Float::class.java)
        val pause = impl.method("pauseBlursOnWindows", Boolean::class.java)
        val depth = impl.field("mDepth")
        val paused = impl.field("mPauseBlurs")
        val allowed = impl.field("mCrossWindowBlursEnabled")
        val refresh = controller.type.method("blurWorkspaceDepthTargets")
        val manager = launcher.field("mStateManager")
        val state = manager.type.field("mState")
        val config = manager.type.field("mConfig")
        val target = config.type.field("targetState")
        val normal =
            loader.loadClass("com.android.launcher3.LauncherState").field("NORMAL").get(null)

        fun onHome(manager: Any): Boolean {
            val next = target.get(config.get(manager))
            return state.get(manager) === normal && (next == null || next === normal)
        }
    }

    private class Layer(val view: View, val pinY: Boolean = false) {
        var x = 1f
        var y = 1f
        private var opacity = 1f
        var visibility = View.VISIBLE
        var offsetY = 0f
        var revealed = false
        var applied = false
        var scale = 1f
        var alpha = 1f

        fun residual(): Boolean =
            view.isVisible &&
                Scene.residual(
                    view.scaleX,
                    view.scaleY,
                    view.alpha,
                    0f,
                    if (pinY) view.translationY else 0f,
                )

        fun draw(s: Float, a: Float) {
            if (view.isGone) return
            x = view.scaleX
            y = view.scaleY
            opacity = view.alpha
            visibility = view.visibility
            offsetY = view.translationY
            if (a == 0f) {
                if (opacity == 0f || visibility != View.VISIBLE) return
                scale = x
                alpha = 0f
                applied = true
                view.alpha = 0f
                return
            }
            if (
                x == s &&
                    y == s &&
                    opacity == a &&
                    (!pinY || offsetY == 0f) &&
                    (visibility == View.VISIBLE || a == 0f)
            )
                return
            scale = s
            alpha = a
            applied = true
            if (a > 0f && visibility == View.INVISIBLE) {
                view.visibility = View.VISIBLE
                revealed = true
            }
            if (pinY && offsetY != 0f) view.translationY = 0f
            if (x != s) view.scaleX = s
            if (y != s) view.scaleY = s
            if (opacity != a) view.alpha = a
        }

        fun restore() {
            if (!applied) return
            applied = false
            if (alpha != 0f && x != scale && view.scaleX == scale) view.scaleX = x
            if (alpha != 0f && y != scale && view.scaleY == scale) view.scaleY = y
            if (opacity != alpha && view.alpha == alpha) view.alpha = opacity
            if (alpha != 0f && pinY && view.translationY == 0f && offsetY != 0f)
                view.translationY = offsetY
            if (visibility == View.INVISIBLE && view.isVisible) view.visibility = visibility
        }

        fun finishHome() {
            if (view.isGone) return
            view.alpha = 1f
            if (pinY && view.translationY != 0f) view.translationY = 0f
            if (revealed && view.isInvisible) view.visibility = View.VISIBLE
        }
    }

    // The search bar already inherits the dock scale.
    private class Search(val view: View, private val base: FloatArray) {
        private val previous = FloatArray(5)
        private var applied = false

        fun residual(): Boolean {
            if (!view.isVisible || !view.isAttachedToWindow) return false
            val x = view.scaleX / base[0]
            val y = view.scaleY / base[1]
            val a = view.alpha / base[2]
            val dx = view.translationX - base[3]
            val dy = view.translationY - base[4]
            if (
                x !in .96f..1.04f ||
                    y !in .96f..1.04f ||
                    a !in .96f..1.04f ||
                    kotlin.math.abs(dx) > 24f ||
                    kotlin.math.abs(dy) > 24f
            )
                return false
            return Scene.residual(x, y, a, dx, dy)
        }

        fun draw() {
            if (!residual()) return
            previous[0] = view.scaleX
            previous[1] = view.scaleY
            previous[2] = view.alpha
            previous[3] = view.translationX
            previous[4] = view.translationY
            applied = true
            if (previous[0] != base[0]) view.scaleX = base[0]
            if (previous[1] != base[1]) view.scaleY = base[1]
            if (previous[2] != base[2]) view.alpha = base[2]
            if (previous[3] != base[3]) view.translationX = base[3]
            if (previous[4] != base[4]) view.translationY = base[4]
        }

        fun restore() {
            if (!applied) return
            applied = false
            if (previous[0] != base[0] && view.scaleX == base[0]) view.scaleX = previous[0]
            if (previous[1] != base[1] && view.scaleY == base[1]) view.scaleY = previous[1]
            if (previous[2] != base[2] && view.alpha == base[2]) view.alpha = previous[2]
            if (previous[3] != base[3] && view.translationX == base[3])
                view.translationX = previous[3]
            if (previous[4] != base[4] && view.translationY == base[4])
                view.translationY = previous[4]
        }
    }

    val task
        get() = scene.task

    val scale
        get() = scene.scale

    val stage
        get() = scene.phase

    private val main = Handler(Looper.getMainLooper())
    private val desktop = Layer(workspace, true)
    private val hotseat = Layer(dock, true)
    private val pages =
        (0 until workspace.childCount).mapNotNull { index ->
            val group = workspace.getChildAt(index) as? ViewGroup
            val content = group?.getChildAt(0)
            if (content?.javaClass?.simpleName == "ShortcutAndWidgetContainer") Layer(content)
            else null
        }
    private val search = api.search(dock)?.let { Search(it.first, it.second) }
    private var effectIndex = 0
    private var effectDensity = 0f
    private var panelAlpha = 1f
    private var drawnPanelAlpha = 1f
    private var dimmed = false
    private var restorePending = false
    private var invalidated = false
    private val restore = Runnable {
        restorePending = false
        desktop.restore()
        hotseat.restore()
        search?.restore()
        for (page in pages) page.restore()
        if (dimmed && recents != null && recents.alpha == drawnPanelAlpha)
            recents.alpha = panelAlpha
        dimmed = false
    }
    private val timeout =
        object : Runnable {
            override fun run() {
                if (closed) return
                runCatching {
                    if (finished(System.nanoTime())) close() else main.postDelayed(this, 100)
                }
                    .onFailure {
                        failed(it)
                        close()
                    }
            }
        }
    private var nativeDepth = api.depth.getFloat(controller)
    private var nativePause = api.paused.getBoolean(controller)
    private var writing = false
    private var closed = false
    private var waiting = false

    private fun finished(now: Long): Boolean {
        if (!scene.finished(now)) return false
        waiting =
            scene.waitingForTail(
                now,
                desktop.residual() || hotseat.residual() || search?.residual() == true,
            ) && workspace.isAttachedToWindow && api.onHome(manager)
        return !waiting
    }

    fun onTouch() {
        if (waiting) close()
    }

    fun start() {
        workspace.viewTreeObserver.addOnPreDrawListener(this)
        workspace.addOnAttachStateChangeListener(this)
        main.postDelayed(timeout, 190)
    }

    fun matches(view: Any?) = workspace === view

    fun retarget(
        next: Int,
        screen: Pose,
        tile: Pose,
        now: Long,
        view: View,
        dock: View,
        depthController: Any,
    ): Boolean {
        if (
            closed ||
                view !== workspace ||
                dock !== hotseat.view ||
                controller !== depthController ||
                !workspace.isAttachedToWindow
        )
            return false
        if (!scene.retarget(next, screen, tile, now)) return false
        waiting = false
        return true
    }

    fun update(phase: Phase, pose: Pose, now: Long) {
        waiting = false
        scene.update(phase, pose, now)
        if (!invalidated) {
            invalidated = true
            workspace.invalidate()
        }
    }

    fun settleHome(now: Long) {
        scene.settleHome(now)
        workspace.invalidate()
    }

    fun depth(value: Float): Float {
        if (writing || closed) return value
        nativeDepth = value
        return scene.depth
    }

    fun pause(value: Boolean): Boolean {
        if (writing || closed) return value
        nativePause = value
        // Launcher may pause wallpaper blur even though addBlurLayer() is empty.
        return value && stage != Phase.HOME
    }

    override fun onPreDraw(): Boolean {
        if (closed) return true
        try {
            invalidated = false
            if (restorePending) {
                main.removeCallbacks(restore)
                restore.run()
            }
            val now = System.nanoTime()
            if (
                finished(now) ||
                    !workspace.isAttachedToWindow ||
                    workspace.rootView.width > workspace.rootView.height
            ) {
                close()
                return true
            }
            scene.sample(now)
            val drawScale = if (waiting) 1f else scale
            val drawAlpha =
                when {
                    waiting -> 1f
                    scene.alpha < 1f / 255f -> 0f
                    else -> scene.alpha
                }
            desktop.draw(drawScale, drawAlpha)
            hotseat.draw(drawScale, drawAlpha)
            if (search != null && scene.returningHome() && api.onHome(manager)) search.draw()
            if (!waiting && recents != null && scene.recentsAlpha < 1f && recents.alpha > 0f) {
                panelAlpha = recents.alpha
                drawnPanelAlpha = panelAlpha * scene.recentsAlpha
                dimmed = true
                recents.alpha = drawnPanelAlpha
            }
            for (page in pages) {
                if (drawAlpha > 0f && page.view.alpha < 1f) page.draw(1f, 1f)
            }
            restorePending = main.postAtFrontOfQueue(restore)
            if (!restorePending) restore.run()
            if (waiting) return true
            writing = true
            try {
                if (stage == Phase.HOME && api.paused.getBoolean(controller))
                    api.pause.invoke(controller, false)
                if (
                    kotlin.math.abs(api.depth.getFloat(controller) - scene.depth) >= 1f / 256f ||
                        scene.depth == 0f && api.depth.getFloat(controller) != 0f
                )
                    api.setDepth.invoke(controller, scene.depth)
            } finally {
                writing = false
            }
            val index = Scene.blurIndex(drawAlpha, scene.blur, api.allowed.getBoolean(controller))
            val density = workspace.resources.displayMetrics.density
            if (index != effectIndex || density != effectDensity) {
                val effect = api.effect(index, density)
                effectIndex = index
                effectDensity = density
                workspace.setRenderEffect(effect)
                dock.setRenderEffect(effect)
            }
            if (FrameLog.enabled) {
                if (stage == Phase.DRAG || stage == Phase.HOME)
                    FrameLog.write("Overview panel=${recents?.alpha} factor=${scene.recentsAlpha}")
                FrameLog.write(
                    "SCENE $stage task=$task scale=$scale a=${scene.alpha} blur=$index depth=${api.depth.getFloat(controller)}"
                )
            }
        } catch (e: Throwable) {
            failed(e)
            close()
        }
        return true
    }

    fun close() {
        if (closed) return
        closed = true
        done(this)
        main.removeCallbacks(timeout)
        if (restorePending) main.removeCallbacks(restore)
        workspace.removeOnAttachStateChangeListener(this)
        val tree = workspace.viewTreeObserver
        if (tree.isAlive) tree.removeOnPreDrawListener(this)
        restore.run()
        if (
            stage == Phase.HOME &&
                scene.alpha > .99f &&
                workspace.isAttachedToWindow &&
                runCatching { api.onHome(manager) }.getOrDefault(false)
        ) {
            desktop.finishHome()
            hotseat.finishHome()
            for (page in pages) page.finishHome()
            if (FrameLog.enabled)
                FrameLog.write(
                    "Home release drawn=$scale native=${workspace.scaleX} dock=${dock.scaleX}/${dock.scaleY} search=${search?.view?.scaleX}/${search?.view?.scaleY}/${search?.view?.alpha} visibility=${dock.visibility} y=${dock.translationY}"
                )
        }
        if (effectIndex != 0) {
            workspace.setRenderEffect(null)
            dock.setRenderEffect(null)
        }
        effectDensity = 0f
        runCatching {
            api.pause.invoke(controller, nativePause)
            api.setDepth.invoke(controller, nativeDepth)
            api.refresh.invoke(controller)
        }
            .onFailure { Log.e("PxLauncher", "Depth restore failed", it) }
    }

    override fun onViewAttachedToWindow(v: View) = Unit

    override fun onViewDetachedFromWindow(v: View) = close()
}
