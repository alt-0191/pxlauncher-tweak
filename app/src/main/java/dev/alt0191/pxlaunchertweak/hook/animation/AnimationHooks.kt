package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.View
import android.view.ViewGroup
import android.view.animation.Interpolator
import dev.alt0191.pxlaunchertweak.HookGroup
import dev.alt0191.pxlaunchertweak.LauncherStatus
import dev.alt0191.pxlaunchertweak.Target.TAG
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.HookCall
import dev.alt0191.pxlaunchertweak.hook.HookRuntime
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import kotlin.math.abs
import kotlin.math.max

internal class AnimationHooks(
    internal val runtime: HookRuntime,
    loader: ClassLoader,
    private val status: LauncherStatus,
    internal val host: String,
) : QuickstepSymbols(loader) {
    internal val stats = status.animations
    internal val motion = Motion {
        if (FrameLog.enabled) FrameLog.write("handoff $it")
    }
        .also { it.stats = stats }
    internal val main = Handler(Looper.getMainLooper())
    internal var backdrop: Backdrop? = null
    internal var launcher = WeakReference<Any>(null)
    @Volatile internal var launcherTask = -1
    internal val cleaning = ThreadLocal<Boolean>()
    internal var openingResult = WeakReference<Any>(null)
    private var launchAnimator = WeakReference<android.animation.AnimatorSet>(null)
    private var preview = WeakReference<Any>(null)
    @Volatile private var launchRequest = 0L
    @Volatile private var lastOpen = 0L
    @Volatile private var enabled = false

    internal class Scope(val owner: Any, val fraction: Float, val preview: Boolean = false) {
        var sampled = false
        var restore: (() -> Unit)? = null
        var adjusted: Pose? = null
    }

    internal val opening = ThreadLocal<Scope>()
    private val closing = ThreadLocal<Scope>()

    private val core = FeatureGate(HookGroup.WINDOW)
    internal val widgetGate = FeatureGate(HookGroup.WIDGET)
    private var widgets: WidgetHandoff? = null
    private val background = FeatureGate(HookGroup.BACKDROP)
    private val reverseGate = FeatureGate(HookGroup.REOPEN)
    internal val bridge = FeatureGate(HookGroup.BRIDGE)
    private var installing = core

    private fun optional(gate: FeatureGate, install: () -> Unit) {
        installing = gate
        try {
            runtime.install(gate.group, install)
        } catch (e: Throwable) {
            gate.unavailable()
            Log.e(TAG, "${gate.group} unavailable", e)
        } finally {
            installing = core
        }
    }

    private fun clearLaunchState() {
        openingResult.clear()
        launchAnimator.clear()
        preview.clear()
        launchRequest = 0L
    }

    internal fun bind(
        method: Executable,
        before: (HookCall) -> Unit = {},
        after: (HookCall) -> Unit = {},
    ) {
        val gate = installing
        runtime.intercept(
            method,
            { enabled && core.ready() && gate.ready() },
            { p ->
                try {
                    before(p)
                } catch (e: Throwable) {
                    p.rollback()
                    recover(gate, e)
                }
            },
            { p -> guard(gate) { after(p) } },
        )
    }

    internal inline fun guard(gate: FeatureGate = core, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            recover(gate, e)
        }
    }

    private fun recover(gate: FeatureGate, error: Throwable) {
        gate.failed(System.nanoTime())
        Log.e(TAG, "Native fallback: ${gate.group}", error)
        status.failed(gate.group, error)
        main.postAtFrontOfQueue {
            if (gate === core || gate === reverseGate || gate === widgetGate)
                runCatching { widgets?.release("fallback") }
            if (gate === widgetGate) return@postAtFrontOfQueue
            if (gate === core || gate === reverseGate) {
                pending?.let { runCatching { replay(it) } }
                val live = active
                if (live != null)
                    runCatching {
                        releaseReversal(live, System.nanoTime(), "fallback")
                        if (
                            controller.get(live.handler) === live.control &&
                                !reversal.cancelled.getBoolean(live.handler) &&
                                !reversal.finishRequested.getBoolean(live.control)
                        )
                            reversal.resume.invoke(live.handler)
                    }
                        .onFailure { Log.w(TAG, "Live release", it) }
                settling = null
                clearLaunchState()
                handler.clear()
                runner.clear()
                lastSimulator.clear()
                lastOpen = 0
                motion.reset()
            }
            if (gate !== bridge) runCatching { backdrop?.close() }
            if (gate !== background)
                restores.forEach { (id, restore) ->
                    if (restores.remove(id, restore)) runCatching { restore.use { it.tx.apply() } }
                }
        }
    }

    fun install() {
        runtime.install(core.group) { installCore() }
        optional(widgetGate) {
            val symbols = WidgetSymbols(this)
            installWidgets(symbols)
            widgets = WidgetHandoff(this, symbols).also { it.install() }
            widget = symbols
        }
        optional(background) { installBackdrop() }
        optional(reverseGate) { installReversal() }
        if (reverseGate.ready()) optional(FeatureGate(HookGroup.CONTROLLER)) { installController() }
        optional(FeatureGate(HookGroup.RECENTS)) { installPriming() }
        optional(bridge) { installBridge() }
        optional(FeatureGate(HookGroup.PROFILE)) { installProfile() }
        optional(FeatureGate(HookGroup.TOUCH)) { installConsumer() }
        enabled = true
    }

    private fun installWidgets(symbols: WidgetSymbols) {
        val f = Float::class.java
        val r = RectF::class.java
        bind(
            symbols.update,
            before = { p ->
                if (!symbols.translucent.getBoolean(p.thisObject))
                    opening.set(
                        Scope(
                            p.thisObject,
                            p[0] as Float,
                            symbols.update.parameterCount == 2 && p[1] == true,
                        )
                    )
            },
            after = {
                val state = opening.get()
                opening.remove()
                state?.restore?.invoke()
            },
        )
        bind(
            symbols.view.type.method("update", r, f, f, f, f),
            before = { p ->
                opening.get()?.let { onIcon(it, p, symbols) }
                closing.get()?.adjusted?.let {
                    p[2] = max(p[2] as Float, 1f - it.alpha)
                    if (widgetGate.ready())
                        guard(widgetGate) {
                            widgets?.close(p)
                            if (active != null) widgets?.matchRadius(p, it)
                        }
                }
            },
        )
        bind(
            symbols.view.type.method("update", f, f, r, f, f),
            before = { p ->
                closing.get()?.adjusted?.let {
                    p[2] = it.rect()
                    if (active != null) p[4] = it.alpha
                }
            },
        )
    }

    private fun installCore() {
        val f = Float::class.java
        val b = Boolean::class.java
        val r = RectF::class.java
        bind(
            launcherClass.method("onCreate", android.os.Bundle::class.java),
            after = { p ->
                widgets?.release("launcher")
                backdrop?.close()
                if (enabled) {
                    launcher = WeakReference(p.thisObject)
                    val activity = p.thisObject as android.app.Activity
                    launcherTask = activity.taskId
                    fullRadius =
                        runCatching {
                                loader
                                    .loadClass(
                                        "com.android.systemui.shared.system.QuickStepContract"
                                    )
                                    .method(
                                        "getWindowCornerRadius",
                                        android.content.Context::class.java,
                                    )
                                    .invoke(null, activity) as Float
                            }
                            .getOrDefault(0f)
                }
            },
        )
        bind(
            loader
                .loadClass(LAUNCHER + "Launcher")
                .method("dispatchTouchEvent", MotionEvent::class.java),
            before = { p ->
                val e = p[0] as MotionEvent
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (background.ready())
                        guard(background) {
                            val bg = backdrop
                            bg?.onTouch()
                            val manager = visual.manager.get(p.thisObject)
                            if (bg == null && manager != null && visual.onHome(manager))
                                (visual.dock.get(p.thisObject) as? View)?.let(visual::measureSearch)
                        }
                    downX = e.x
                    downY = e.y
                    downTime = System.nanoTime()
                }
            },
        )
        bind(
            openUpdate,
            before = { p ->
                if (rotation.getInt(p.thisObject) == 0)
                    opening.set(
                        Scope(
                            p.thisObject,
                            p[0] as Float,
                            openUpdate.parameterCount == 2 && p[1] == true,
                        )
                    )
            },
            after = {
                val state = opening.get()
                opening.remove()
                state?.restore?.invoke()
            },
        )
        bind(
            springUpdate,
            before = { p ->
                if (active?.owner === p.thisObject) {
                    p.result = null
                } else closing.set(Scope(p.thisObject, p[1] as Float))
            },
            after = { if (!it.consumed) closing.remove() },
        )
        bind(
            icon.method("update", f, r, f, f, f, b, Int::class.java),
            before = { p ->
                if (p[5] == true) opening.get()?.let { onIcon(it, p) }
                else closing.get()?.adjusted?.let { syncIcon(p, it) }
            },
        )
        for (cl in listOf(simulator, spring)) {
            bind(
                cl.method("onBuildTargetParams", properties, target, params),
                after = { p ->
                    if (enabled && !p.hasThrowable()) onTarget(p, cl == spring)
                },
            )
        }
        bind(
            loader
                .loadClass(QS + "SwipeUpAnimationLogic")
                .method(
                    "getWindowAnimationToHomeInternal",
                    factory.type,
                    r,
                    params,
                    simulator,
                    r,
                    Matrix::class.java,
                ),
            before = { p ->
                if (
                    (!iconFactory.isInstance(p[0]) && !widgetFactory(p[0])) ||
                        !(p[5] as Matrix).isIdentity
                )
                    return@bind
                val set = targetSet.get(p[2]) ?: return@bind
                val app = (targets.get(set) as? Array<*>)?.singleOrNull() ?: return@bind
                val start =
                    motion.dragStart(p[3] ?: return@bind, targetId.getInt(app), System.nanoTime())
                        ?: return@bind
                p[4] = start.rect()
            },
        )
        bind(
            swipe.method("resetStateForAnimationCancel"),
            before = { cleaning.set(true) },
            after = { cleaning.remove() },
        )
        installLaunchGesture()
        val result = loader.loadClass(LAUNCHER + "LauncherAnimationRunner\$AnimationResult")
        val finish = result.method("finish")
        val initialized = result.field("mInitialized")
        val finished = result.field("mFinished")
        bind(
            result.method(
                "setAnimation",
                android.animation.AnimatorSet::class.java,
                android.content.Context::class.java,
                Runnable::class.java,
                Boolean::class.java,
            ),
            before = { p ->
                if (p.thisObject === openingResult.get()) {
                    launchAnimator = WeakReference(p[0] as? android.animation.AnimatorSet)
                }
                if (p[0] != null && finished.getBoolean(p.thisObject)) {
                    Log.w(TAG, "Launcher ended result before setAnimation")
                }
            },
        )
        bind(
            finish,
            before = { p ->
                val now = System.nanoTime()
                if (p.thisObject !== openingResult.get()) return@bind
                clearLaunchState()
                // Let the same-dispatch setAnimation call install its finish listener first.
                if (
                    cleaning.get() == true &&
                        inMerge.get() != true &&
                        !initialized.getBoolean(p.thisObject)
                ) {
                    val obj = p.thisObject
                    if (
                        main.post {
                            guard {
                                if (!initialized.getBoolean(obj) && !finished.getBoolean(obj))
                                    runtime.original(finish, obj)
                            }
                        }
                    ) {
                        p.result = null
                        return@bind
                    }
                }
                if (
                    (cleaning.get() == true || now - touchStart in 0L..95_000_000L) &&
                        now - lastOpen in 0L..110_000_000L &&
                        inMerge.get() != true
                ) {
                    val obj = p.thisObject
                    if (main.postDelayed({ guard { runtime.original(finish, obj) } }, 80L)) {
                        p.result = null
                    }
                }
            },
        )
        bind(
            loader
                .loadClass(LAUNCHER + "QuickstepTransitionManager\$AppLaunchAnimationRunner")
                .method(
                    "onAnimationStart",
                    Int::class.java,
                    java.lang.reflect.Array.newInstance(target, 0).javaClass,
                    java.lang.reflect.Array.newInstance(target, 0).javaClass,
                    java.lang.reflect.Array.newInstance(target, 0).javaClass,
                    result,
                ),
            before = { p ->
                settling = null
                sourceChecked = false
                launchSource = null
                motion.openingDuration =
                    (500_000_000.0 * android.animation.ValueAnimator.getDurationScale()).toLong()
                launchAnimator.clear()
                openingResult = WeakReference(p[4])
                preview.clear()
                launchRequest = System.nanoTime()
                lastOpen = 0
                touchStart = 0
            },
        )
        bind(
            spring.method("onAnimationSuccess", android.animation.Animator::class.java),
            before = { p ->
                if (active == null && motion.owns(p.thisObject))
                    backdrop?.settleHome(System.nanoTime())
            },
        )
        bind(
            spring.method("onCancel"),
            before = { p ->
                val now = System.nanoTime()
                val live = active
                if (live != null && live.owner === p.thisObject) {
                    if (
                        touchStart > live.path.start ||
                            controller.get(live.handler) !== live.control ||
                            reversal.cancelled.getBoolean(live.handler) ||
                            reversal.finishRequested.getBoolean(live.control)
                    ) {
                        releaseReversal(
                            live,
                            now,
                            "spring_cancel",
                            drain = touchStart <= live.path.start,
                        )
                    }
                } else motion.beforeCancel(p.thisObject, now)
            },
        )
        installRecents()
    }

    private fun installLaunchGesture() {
        val manager = loader.loadClass(LAUNCHER + "QuickstepTransitionManager")
        bind(
            manager.method(
                "getActivityLaunchOptions",
                View::class.java,
                loader.loadClass(LAUNCHER + "model.data.ItemInfo"),
            ),
            after = { p ->
                if (enabled && !p.hasThrowable() && p.result != null && p[0] is View)
                    launchRequest = System.nanoTime()
            },
        )
        val consumer = loader.loadClass(QS + "inputconsumers.OtherActivityInputConsumer")
        bind(
            consumer.method("startTouchTrackingForWindowAnimation", Long::class.java),
            before = {
                settling = null
                touchStart = System.nanoTime()
                preview.get()?.let { owner ->
                    motion.resumePreview(owner, touchStart)?.let { pose ->
                        lastOpen = touchStart
                        backdrop?.update(Phase.OPEN, pose, touchStart)
                    }
                }
                if (FrameLog.enabled) FrameLog.write("start tracking")
            },
        )
    }

    private fun installProfile() {
        val manager = loader.loadClass(LAUNCHER + "QuickstepTransitionManager")
        val horizontal = manager.field("mOpeningXInterpolator")
        val emphasized = manager.field("mOpeningInterpolator")
        val ctor =
            manager.declaredConstructors.single { constructor ->
                constructor.parameterCount == 1 &&
                    launcherClass.isAssignableFrom(constructor.parameterTypes[0])
            }
        bind(
            ctor,
            after = { p ->
                if (p.hasThrowable()) return@bind
                val res = (p[0] as android.content.Context).resources
                val id = res.getIdentifier("starting_surface_icon_size", "dimen", "android")
                val size =
                    if (id != 0) res.getDimensionPixelSize(id).toFloat()
                    else 108f * res.displayMetrics.density
                val x = horizontal.get(p.thisObject) as Interpolator
                val y = emphasized.get(p.thisObject) as Interpolator
                motion.profile =
                    OpeningProfile(size, Easing(x::getInterpolation), Easing(y::getInterpolation))
            },
        )
    }

    private fun installConsumer() {
        val consumer = loader.loadClass(QS + "inputconsumers.OtherActivityInputConsumer")
        // The defer-down flag immediately follows GestureState, before the completion callback.
        fun deferIndex(types: Array<Class<*>>) =
            types.indices.singleOrNull { i ->
                i > 0 &&
                    i < types.lastIndex &&
                    types[i] == Boolean::class.java &&
                    types[i - 1] == gesture.type &&
                    types[i + 1] == java.util.function.Consumer::class.java
            }
        val ctor = consumer.declaredConstructors.single { deferIndex(it.parameterTypes) != null }
        val index = checkNotNull(deferIndex(ctor.parameterTypes))
        bind(
            ctor,
            before = { p ->
                if (launchInProgress() && p[index] == false) p[index] = true
            },
        )
    }

    internal fun launchInProgress(): Boolean {
        if (active != null) return false
        if (openingResult.get() != null && launchAnimator.get()?.isStarted == true) return true
        val now = System.nanoTime()
        val wait =
            if (preview.get() != null && openingResult.get() != null) 500_000_000L else 200_000_000L
        return (launchRequest != 0L && now - launchRequest in 0L..wait) ||
            (openingResult.get() != null && lastOpen != 0L && now - lastOpen in 0L..95_000_000L)
    }

    private fun Pose.rect() = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    internal var widgetTask = -1
    internal var widgetPoint: RectF? = null
    internal var handler = WeakReference<Any>(null)
    internal var runner = WeakReference<Any>(null)
    internal var homeTask = -1
    @Volatile internal var active: Reversal? = null
    internal var lastSimulator = WeakReference<Any>(null)
    internal var settling: Settling? = null

    internal class Settling(
        val path: ReopenPath,
        val runner: WeakReference<Any>,
        val simulator: WeakReference<Any>,
        val until: Long,
    )

    internal class Reversal(
        val path: ReopenPath,
        val owner: Any,
        val handler: Any,
        val control: Any,
    ) {
        val timeline = ReopenTimeline(path)
        var drawing: Pose? = null
        var resuming = false
        var stop: (() -> Unit)? = null
        var deferredFinish: (() -> Unit)? = null
    }

    private val liveUpdate by lazy { runtime.originalInvoker(springUpdate) }

    internal fun drawLive(live: Reversal, time: Long) {
        val pose = live.path.at(time)
        val fraction = live.path.playbackFraction(time)
        if (FrameLog.enabled)
            FrameLog.write(
                "LIVE task=${live.path.task} w=${pose.w} h=${pose.h} " +
                    "r=${pose.radius} target=${live.path.screen.radius} t=${time-live.path.start}"
            )
        val scope = Scope(live.owner, fraction)
        live.drawing = pose
        closing.set(scope)
        try {
            liveUpdate.invoke(live.owner, pose.rect(), fraction)
            if (scope.adjusted === pose && active === live) {
                live.timeline.record(time, pose)
                stats.frame(live.timeline, System.nanoTime())
            }
        } finally {
            closing.remove()
            live.drawing = null
        }
    }

    internal class Tap(
        val proxy: Any,
        val down: MotionEvent,
        val area: RectF,
        val owner: Any,
        val tileWidth: Float = area.width(),
    )

    internal var pending: Tap? = null

    internal val handover = ThreadLocal<Bridge>()
    @Volatile internal var touchStart = 0L
    internal val inMerge = ThreadLocal<Boolean>()

    internal class Bridge(
        val id: Int,
        val pose: Pose,
        val apply: SurfaceControl.Transaction,
        val restore: SurfaceControl.Transaction,
        val callback: Any,
    ) {
        var merged = false
    }

    internal class Restore(val tx: SurfaceControl.Transaction, val home: HomeFrame?) :
        AutoCloseable {
        override fun close() {
            tx.close()
            home?.release()
        }
    }

    internal val restores = java.util.concurrent.ConcurrentHashMap<Int, Restore>()
    internal val corner =
        SurfaceControl.Transaction::class
            .java
            .method(
                "setCornerRadius",
                SurfaceControl::class.java,
                Float::class.java,
            )

    internal fun place(t: SurfaceControl.Transaction, leash: SurfaceControl, change: Change) {
        val v = matrixValues.get()!!
        change.matrix.getValues(v)
        t.setCrop(leash, change.crop)
            .setScale(leash, v[0], v[4])
            .setPosition(leash, v[2], v[5])
            .setAlpha(leash, change.pose.alpha)
        corner.invoke(t, leash, change.localRadius)
    }

    @Volatile internal var openScreen: Rect? = null
    @Volatile private var fullRadius = 0f

    private fun syncIcon(p: HookCall, pose: Pose) {
        p[0] = 1f - pose.alpha
        p[1] =
            RectF(
                pose.x - pose.w / 2,
                pose.y - pose.h / 2,
                pose.x + pose.w / 2,
                pose.y + pose.h / 2,
            )
        p[4] = pose.radius
    }

    private fun onIcon(scope: Scope, p: HookCall, symbols: WidgetSymbols? = null) {
        val widget = symbols != null
        val owner = scope.owner
        if (scope.sampled || widget != widgetOpening(owner)) return
        if (p.thisObject !== (symbols?.view ?: launchIcon).get(owner)) return
        scope.sampled = true
        val surfaces = (symbols?.apps ?: allSurfaces).get(owner) as Array<*>
        val app = surfaces.singleOrNull { mode.getInt(it) == 1 } ?: return
        if ((launchLeash.get(app) as? SurfaceControl)?.isValid != true) return
        val matrix = (symbols?.matrix ?: launchMatrix).get(owner) as Matrix
        val crop = (symbols?.crop ?: launchCrop).get(owner) as Rect
        val bounds = launchBounds.get(app) as? Rect ?: return
        val id = launchId.getInt(app)
        val r = (symbols?.radius ?: windowRadius).get(owner)
        if (scope.fraction <= .01f || fullRadius <= 0f) {
            val end = radiusEnd.getFloat(r)
            if (end.isFinite() && end in 0f..bounds.width() * .5f) fullRadius = end
        }
        if (scope.preview) {
            val tile = p[if (widget) 0 else 1] as RectF
            if (
                scope.fraction > .01f ||
                    tile.isEmpty ||
                    bounds.isEmpty ||
                    bounds.left != 0 ||
                    bounds.top != 0 ||
                    bounds.width() >= bounds.height()
            )
                return
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            val screen = screenPose(w, h)
            val pose =
                Pose(
                    tile.centerX(),
                    tile.centerY(),
                    tile.width(),
                    tile.height(),
                    if (widget) value.getFloat(r) else p[4] as Float,
                    0f,
                )
            if (!pose.valid() || pose.w >= w || pose.h >= h) return
            val now = System.nanoTime()
            val shown = motion.preview(owner, id, screen, pose, now, widget)
            if (!motion.owns(owner)) return
            if (shown != null && !widget) syncIcon(p, shown)
            openScreen = Rect(bounds)
            preview = WeakReference(owner)
            lastOpen = now
            scene(owner, id, Phase.OPEN, screen, pose, shown ?: pose, now, 0f)
            if (FrameLog.enabled)
                FrameLog.write("preview $id w=${pose.w} h=${pose.h} x=${pose.x} y=${pose.y}")
            return
        }
        if (scope.fraction <= .01f) {
            widgetTask = if (widget) id else -1
            widgetPoint = null
            if (widget && System.nanoTime() - downTime in 0L..950_000_000L) {
                val slop =
                    40f * (p.thisObject as android.view.View).resources.displayMetrics.density
                widgetPoint = RectF(downX - slop, downY - slop, downX + slop, downY + slop)
            }
        }
        val a = (symbols?.alpha ?: iconAlpha).get(owner)
        val oldA = value.getFloat(a)
        val oldR = value.getFloat(r)
        val change =
            update(
                owner,
                id,
                Phase.OPEN,
                bounds,
                matrix,
                crop,
                if (widget) oldR else p[4] as Float,
                if (widget) oldA else 1f - (p[0] as Float),
                scope.fraction,
            )
        if (change == null) {
            if (widget && widgetGate.ready() && motion.owns(owner))
                guard(widgetGate) {
                    widgets?.capture(p, id, oldA)
                }
            return
        }
        val saved = buffers.get()!!.takeUnless { it.saving } ?: Buffers()
        saved.saving = true
        saved.savedMatrix.set(matrix)
        saved.savedCrop.set(crop)
        scope.restore = {
            matrix.set(saved.savedMatrix)
            crop.set(saved.savedCrop)
            saved.saving = false
            value.setFloat(a, oldA)
            value.setFloat(r, oldR)
        }
        matrix.set(change.matrix)
        crop.set(change.crop)
        if (widget) {
            value.setFloat(a, change.pose.alpha)
            value.setFloat(r, change.localRadius * checkNotNull(symbols).scale.getFloat(owner))
            p[0] = change.pose.rect()
            p[2] = 1f - change.pose.alpha
            if (widgetGate.ready() && motion.owns(owner))
                guard(widgetGate) {
                    widgets?.matchRadius(p, change.pose)
                    widgets?.capture(p, id, change.pose.alpha)
                }
        } else {
            value.setFloat(a, 1f - change.pose.alpha)
            value.setFloat(r, change.localRadius)
            motion.reopenProgress(owner)?.let { p[2] = it }
            syncIcon(p, change.pose)
        }
    }

    // A simulator may write again inside resumeLastTask().
    private fun onTarget(p: HookCall, home: Boolean) {
        val props = p[0] ?: return
        val app = p[1] ?: return
        val transform = p[2] ?: return
        val set = targetSet.get(transform) ?: return
        if ((targets.get(set) as? Array<*>)?.singleOrNull() !== app) return
        if ((targetLeash.get(app) as? SurfaceControl)?.isValid != true) return
        val bounds = targetBounds.get(app) as? Rect ?: return
        val owner = p.thisObject
        val matrix = (if (home) homeMatrix else dragMatrix).get(owner) as Matrix
        val crop = (if (home) homeCrop else dragCrop).get(owner) as Rect
        val radius = if (home) homeRadius.invoke(transform) else dragRadius.invoke(owner)
        val phase = if (home) Phase.HOME else Phase.DRAG
        val id = targetId.getInt(app)
        val live = active
        val end = settling
        val now = System.nanoTime()
        val change =
            when {
                live != null && live.path.task == id ->
                    transform(live.drawing ?: live.timeline.submitted ?: live.path.origin, bounds)
                end != null &&
                    end.path.task == id &&
                    now <= end.until &&
                    (owner === end.runner.get() || owner === end.simulator.get()) ->
                    transform(end.path.screen, bounds)
                else ->
                    update(
                        owner,
                        id,
                        phase,
                        bounds,
                        matrix,
                        crop,
                        radius as Float,
                        targetAlpha.getFloat(transform),
                        closing.get()?.fraction ?: 0f,
                    ) ?: return
            }
        if (live != null && live.path.task == id && live.owner === owner)
            backdrop?.takeIf { it.task == id }?.update(Phase.OPEN, change.pose, now)
        setMatrix.invoke(props, change.matrix)
        setCrop.invoke(props, change.crop)
        setRadius.invoke(props, change.localRadius)
        setAlpha.invoke(props, change.pose.alpha)
        if (home) closing.get()?.adjusted = change.pose
    }

    internal class Change(
        val pose: Pose,
        val matrix: Matrix,
        val crop: Rect,
        val localRadius: Float,
    )

    private var launchSource: Pose? = null
    private var sourceChecked = false
    private var sourceTask = -1

    private fun scene(
        owner: Any,
        task: Int,
        phase: Phase,
        screen: Pose,
        native: Pose,
        pose: Pose,
        now: Long,
        progress: Float,
    ) {
        if (!background.ready() || Looper.myLooper() !== Looper.getMainLooper()) return
        if (backdrop == null) {
            if (phase == Phase.OPEN && sourceChecked && sourceTask == task) return
            if (
                phase == Phase.DRAG &&
                    (sourceTask != task || launchSource == null || pose === native)
            )
                return
        }
        guard(background) {
            updateBackdrop(owner, task, phase, screen, native, pose, now, progress)
        }
    }

    private fun updateBackdrop(
        owner: Any,
        task: Int,
        phase: Phase,
        screen: Pose,
        native: Pose,
        pose: Pose,
        now: Long,
        progress: Float,
    ) {
        val previous = backdrop
        if (
            phase == Phase.OPEN &&
                progress >= .999f &&
                pose.w >= screen.w * .999f &&
                pose.h >= screen.h * .999f
        ) {
            previous?.close()
            launchSource = null
            return
        }
        if (previous?.task != task) {
            if (
                (phase == Phase.DRAG && (sourceTask != task || launchSource == null)) ||
                    progress > .4f
            ) {
                previous?.close()
                return
            }
            val l = launcher.get() ?: return
            val w = visual.workspace.get(l) as? ViewGroup ?: return
            val d = visual.dock.get(l) as? View ?: return
            val c = visual.controller.get(l) ?: return
            if (!w.isAttachedToWindow) return
            val tile =
                if (phase == Phase.DRAG) {
                    launchSource ?: return
                } else if (phase == Phase.OPEN) {
                    sourceTask = task
                    sourceChecked = true
                    launchSource = null
                    val symbols = widget
                    val source =
                        if (symbols != null && symbols.open.isInstance(owner))
                            symbols.original.get(symbols.view.get(owner))
                        else visual.originalIcon.get(launchIcon.get(owner))
                    var parent = source as? View
                    while (parent != null && parent !== w && parent !== d) parent =
                        parent.parent as? View
                    if (parent == null) {
                        previous?.close()
                        return
                    }
                    launchSource = native
                    // A normal launch only needs its source recorded until a gesture takes over.
                    if (previous == null && motion.reopenProgress(owner) == null) return
                    if (previous?.retarget(task, screen, native, now, w, d, c) == true) {
                        previous.update(phase, pose, now)
                        return
                    }
                    native
                } else {
                    val f = factory.get(owner)
                    val rect =
                        when {
                            widgetFactory(f) -> checkNotNull(widget).destination.invoke(f)
                            iconFactory.isInstance(f) -> destination.invoke(f)
                            else -> return
                        }
                            as? RectF ?: return
                    native.copy(w = rect.width(), h = rect.height())
                }
            previous?.close()
            val scene = Scene(task, screen, tile, phase != Phase.HOME)
            if (phase == Phase.DRAG)
                scene.inherit(w.scaleX, w.alpha, visual.depth.getFloat(c), pose)
            backdrop =
                Backdrop(
                        scene,
                        w,
                        d,
                        visual.panel.get(l) as? View,
                        c,
                        visual,
                        visual.manager.get(l) ?: return,
                        { recover(background, it) },
                    ) {
                        if (backdrop === it) backdrop = null
                    }
                    .also { it.start() }
        }
        backdrop?.update(phase, pose, now)
    }

    private val matrixValues = ThreadLocal.withInitial { FloatArray(9) }

    private class Buffers {
        val matrix = Matrix()
        val crop = Rect()
        val savedMatrix = Matrix()
        val savedCrop = Rect()
        var saving = false
    }

    private val buffers = ThreadLocal.withInitial { Buffers() }
    @Volatile private var display: Pose? = null

    private fun screenPose(w: Float, h: Float): Pose {
        val radius = fullRadius
        display?.let { if (it.w == w && it.h == h && it.radius == radius) return it }
        return Pose(w / 2, h / 2, w, h, radius, 1f).also { display = it }
    }

    private fun update(
        owner: Any,
        task: Int,
        phase: Phase,
        bounds: Rect,
        matrix: Matrix,
        crop: Rect,
        radius: Float,
        alpha: Float,
        progress: Float,
    ): Change? {
        if (
            bounds.left != 0 ||
                bounds.top != 0 ||
                bounds.width() >= bounds.height() ||
                bounds.isEmpty ||
                crop.isEmpty ||
                !matrix.rectStaysRect()
        )
            return null
        val v = matrixValues.get()!!
        matrix.getValues(v)
        if (v[0] <= 0 || v[4] <= 0 || abs(v[1]) + abs(v[3]) > .001f || !matrix.isAffine) return null
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        val screen = screenPose(w, h)
        val native =
            Pose(
                v[0] * crop.exactCenterX() + v[2],
                v[4] * crop.exactCenterY() + v[5],
                crop.width() * v[0],
                crop.height() * v[4],
                if (phase == Phase.OPEN) radius else radius * v[0],
                alpha,
                WindowContent(v[0], v[4], crop.exactCenterX(), crop.exactCenterY()),
            )
        val now = System.nanoTime()
        val chosen =
            motion.frame(
                owner,
                task,
                phase,
                screen,
                native,
                now,
                progress,
                phase == Phase.OPEN && widgetOpening(owner),
            )
        if (motion.owns(owner)) {
            if (phase == Phase.OPEN && progress < .96f) {
                if (openScreen != bounds) openScreen = Rect(bounds)
                lastOpen = now
                preview.clear()
                launchRequest = 0
            }
            if (phase == Phase.HOME && runner.get() !== owner) {
                runner = WeakReference(owner)
                homeTask = task
            }
            if (phase == Phase.DRAG && lastSimulator.get() !== owner)
                lastSimulator = WeakReference(owner)
            if (
                phase == Phase.DRAG &&
                    widgetGate.ready() &&
                    Looper.myLooper() === Looper.getMainLooper()
            )
                guard(widgetGate) { widgets?.drag(task, chosen ?: native, now) }
            scene(owner, task, phase, screen, native, chosen ?: native, now, progress)
        }
        if (FrameLog.enabled)
            FrameLog.write(
                "$phase $task " +
                    System.identityHashCode(owner) +
                    " p=" +
                    (progress * 1000).toInt() +
                    " n=" +
                    native.w.toInt() +
                    "x" +
                    native.h.toInt() +
                    " a=" +
                    (alpha * 100).toInt() +
                    " out=" +
                    (chosen?.w?.toInt() ?: "-") +
                    (chosen?.let {
                        " x=${it.x.toInt()} y=${it.y.toInt()} h=${it.h.toInt()} alpha=${(it.alpha*100).toInt()}"
                    } ?: "") +
                    " r=${chosen?.radius ?: native.radius} target=$fullRadius"
            )
        val pose = chosen ?: return null
        return transform(pose, bounds, phase == Phase.OPEN)
    }

    internal fun transform(pose: Pose, bounds: Rect, copied: Boolean = false): Change {
        val p = pose.placement(bounds.width(), bounds.height())
        // Only the opening hook copies the values before returning. Other targets may retain them.
        val buffer = if (copied) buffers.get() else null
        val source = buffer?.crop ?: Rect()
        source.set(p.left, p.top, p.left + p.w, p.top + p.h)
        val result = buffer?.matrix ?: Matrix()
        result.setScale(p.sx, p.sy)
        result.postTranslate(p.tx, p.ty)
        return Change(pose, result, source, pose.radius / p.sx)
    }
}
