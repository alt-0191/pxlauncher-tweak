package dev.alt0191.pxlaunchertweak.hook.animation

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.util.FloatProperty
import android.util.Log
import dev.alt0191.pxlaunchertweak.HookGroup
import dev.alt0191.pxlaunchertweak.LauncherStatus
import dev.alt0191.pxlaunchertweak.Target.TAG
import dev.alt0191.pxlaunchertweak.hook.FrameLog
import dev.alt0191.pxlaunchertweak.hook.HookCall
import dev.alt0191.pxlaunchertweak.hook.HookRuntime
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.ref.WeakReference
import java.lang.reflect.Method

private class FolderSpring(
    val target: Any,
    val name: String,
    val clip: Boolean,
    val builder: Any,
    val animator: ValueAnimator,
)

private class FolderOpen(val folder: Any) {
    val springs = ArrayList<FolderSpring>()
    lateinit var set: AnimatorSet
}

private class FolderClose(val folder: Any, private val content: Any, val color: Float?) {
    private val values = java.util.IdentityHashMap<Any, MutableMap<String, FolderMotion>>()
    var reveal: FolderMotion? = null
        private set

    val resumed = ArrayList<ValueAnimator>()

    fun save(spring: FolderSpring, sample: FolderMotion) {
        if (spring.clip) {
            if (spring.target === folder) reveal = sample
        } else values.getOrPut(spring.target) { HashMap() }[spring.name] = sample
    }

    fun get(target: Any, name: String, clip: Boolean) =
        when {
            !clip -> values[target]?.get(name)
            target === folder || target === content -> reveal
            else -> null
        }
}

private fun AnimatorSet.colorAnimator() =
    childAnimations.filterIsInstance<ObjectAnimator>().firstOrNull { it.propertyName == "color" }

// Capture open springs before handleClose resets them.
internal fun installFolders(loader: ClassLoader, runtime: HookRuntime, status: LauncherStatus) {
    val gate = FeatureGate(HookGroup.FOLDER)
    fun bind(method: Method, before: (HookCall) -> Unit, after: (HookCall) -> Unit) {
        fun guarded(call: HookCall, first: Boolean) {
            try {
                if (first) before(call) else after(call)
            } catch (error: Throwable) {
                if (first) call.rollback()
                gate.failed(System.nanoTime())
                status.failed(gate.group, error)
                Log.w(TAG, "Folder animation unavailable", error)
            }
        }
        runtime.intercept(method, gate::ready, { guarded(it, true) }, { guarded(it, false) })
    }

    val folder = loader.loadClass(LAUNCHER + "folder.Folder")
    val current = folder.field("mCurrentAnimator")
    val content = folder.field("mContent")
    val skip =
        listOf("mIsAnimatingClosed", "mIsDragInProgress", "mIsEditingName", "mDestroyed").map {
            folder.field(it)
        }
    val manager = loader.loadClass(LAUNCHER + "folder.FolderAnimationSpringBuilderManager")
    val owner = manager.field("folder")
    val clip = loader.loadClass(LAUNCHER + "graphics.ShapeDelegate\$ClipSpringAnimBuilder")
    val clipTarget = clip.field("target")
    val spring = loader.loadClass(LAUNCHER + "anim.SpringAnimationBuilder")
    val start = spring.field("mStartValue")
    val end = spring.field("mEndValue")
    val velocity = spring.field("mVelocity")
    val duration = spring.field("mDuration")
    val a = spring.field("a")
    val b = spring.field("b")
    val beta = spring.field("beta")
    val gamma = spring.field("gamma")

    var running = WeakReference<FolderOpen>(null)
    val building = ThreadLocal<FolderOpen>()
    val pendingClose = ThreadLocal<FolderClose>()
    val closing = ThreadLocal<FolderClose>()
    var unsupportedReported = false

    bind(
        folder.method("handleClose", Boolean::class.java),
        before = { p ->
            val open = running.get() ?: return@bind
            val view = p.thisObject
            if (
                p[0] != true ||
                    view !== open.folder ||
                    current.get(view) !== open.set ||
                    !open.set.isStarted ||
                    skip.any { it.getBoolean(view) }
            )
                return@bind
            val close =
                FolderClose(
                    view,
                    content.get(view) ?: return@bind,
                    open.set.colorAnimator()?.animatedFraction,
                )
            for (item in open.springs) {
                val s = item.builder
                val sample =
                    FolderMotion.sample(
                        item.animator.animatedFraction,
                        duration.getFloat(s),
                        end.getFloat(s),
                        a.getDouble(s),
                        b.getDouble(s),
                        beta.getDouble(s),
                        gamma.getDouble(s),
                    )
                if (!sample.value.isFinite() || !sample.velocity.isFinite()) return@bind
                close.save(item, sample)
            }
            if (FrameLog.enabled)
                FrameLog.write(
                    "folder capture count=${open.springs.size} reveal=${close.reveal?.value}"
                )
            if (close.reveal != null) {
                pendingClose.set(close)
            } else if (!unsupportedReported) {
                unsupportedReported = true
                val cause =
                    UnsupportedOperationException("Expressive folder spring path unavailable")
                status.failed(HookGroup.FOLDER, cause, "handleClose")
                Log.w(TAG, "Expressive folder spring path unavailable")
            }
        },
        after = { pendingClose.remove() },
    )

    bind(
        manager.method("createAnimatorSet", Boolean::class.java),
        before = { p ->
            val view = owner.get(p.thisObject) ?: return@bind
            if (p[0] == true) building.set(FolderOpen(view))
            else pendingClose.get()?.takeIf { it.folder === view }?.let { closing.set(it) }
        },
        after = { p ->
            val open = building.get()
            val close = closing.get()
            building.remove()
            closing.remove()
            val set = p.result as? AnimatorSet ?: return@bind
            if (open != null) {
                open.set = set
                running = WeakReference(open)
                set.addListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            if (running.get() === open) running.clear()
                            animation.removeListener(this)
                        }
                    }
                )
            } else if (close != null) {
                for (child in close.resumed) {
                    child.startDelay = 0L
                    child.setCurrentFraction(0f)
                }
                close.color?.let { fraction ->
                    set.colorAnimator()?.let { color ->
                        val curve = color.interpolator
                        color.interpolator =
                            android.animation.TimeInterpolator {
                                1f - fraction * (1f - curve.getInterpolation(it))
                            }
                        color.setCurrentFraction(0f)
                    }
                }
                if (FrameLog.enabled)
                    FrameLog.write(
                        "folder resume count=${close.resumed.size} reveal=${close.reveal?.value}"
                    )
            }
        },
    )

    bind(
        spring.method("build", Any::class.java, FloatProperty::class.java),
        before = { p ->
            val close = closing.get() ?: return@bind
            val obj = p[0] ?: return@bind
            val isClip = clip.isInstance(obj)
            val target = if (isClip) clipTarget.get(obj) else obj
            val value = close.get(target, (p[1] as FloatProperty<*>).name, isClip) ?: return@bind
            val builder = p.thisObject
            start.setFloat(builder, value.value)
            velocity.setFloat(builder, value.reversalVelocity(end.getFloat(builder)))
        },
        after = { p ->
            val open = building.get()
            val close = closing.get()
            if (open == null && close == null) return@bind
            val animator = p.result as? ValueAnimator ?: return@bind
            val obj = p[0] ?: return@bind
            val isClip = clip.isInstance(obj)
            val target = if (isClip) clipTarget.get(obj) else obj
            val name = (p[1] as FloatProperty<*>).name
            if (open != null)
                open.springs.add(FolderSpring(target, name, isClip, p.thisObject, animator))
            else if (close != null && close.get(target, name, isClip) != null)
                close.resumed.add(animator)
        },
    )
}
