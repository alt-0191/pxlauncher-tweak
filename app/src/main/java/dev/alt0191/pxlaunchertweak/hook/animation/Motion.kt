package dev.alt0191.pxlaunchertweak.hook.animation

import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min

enum class Phase {
    OPEN,
    DRAG,
    HOME,
}

private const val POSE_HOLD_NS = 145_000_000L

// Screen pixels; velocity in px/s.
data class Pose
@JvmOverloads
constructor(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val radius: Float,
    val alpha: Float,
    val content: WindowContent? = null,
) {
    operator fun plus(b: Pose) =
        Pose(x + b.x, y + b.y, w + b.w, h + b.h, radius + b.radius, alpha + b.alpha)

    operator fun minus(b: Pose) =
        Pose(x - b.x, y - b.y, w - b.w, h - b.h, radius - b.radius, alpha - b.alpha)

    operator fun times(k: Float) = Pose(x * k, y * k, w * k, h * k, radius * k, alpha * k)

    fun mix(b: Pose, k: Float) =
        Pose(
            x + (b.x - x) * k,
            y + (b.y - y) * k,
            w + (b.w - w) * k,
            h + (b.h - h) * k,
            radius + (b.radius - radius) * k,
            alpha + (b.alpha - alpha) * k,
        )

    fun valid() = w > 1 && h > 1 && (x + y + w + h + radius + alpha).isFinite()

    fun bounded(screen: Pose): Pose {
        val width = w.coerceIn(2f, screen.w)
        val height = h.coerceIn(2f, screen.h)
        return Pose(
            x.coerceIn(width / 2, screen.w - width / 2),
            y.coerceIn(height / 2, screen.h - height / 2),
            width,
            height,
            radius.coerceIn(0f, min(width, height) / 2),
            alpha.coerceIn(0f, 1f),
            content,
        )
    }

    fun placement(width: Int, height: Int) =
        (content ?: WindowContent.cover(this, width.toFloat(), height.toFloat())).resolve(
            this,
            width,
            height,
        )

    companion object {
        val ZERO = Pose(0f, 0f, 0f, 0f, 0f, 0f)
    }
}

internal fun smooth(u: Float): Float {
    val t = u.coerceIn(0f, 1f)
    return t * t * (3 - 2 * t)
}

// Clamp incoming velocity only when it would overshoot.
internal class Spring(private var value: Float, speed: Float = 0f) {
    var speed = speed
        private set

    fun reset(initial: Float) {
        value = initial
        speed = 0f
    }

    fun halt() {
        speed = 0f
    }

    fun advance(to: Float, dt: Float, omega: Float): Float {
        if (dt <= 0f) return value
        val delta = value - to
        val v = if (speed * delta < 0f && abs(speed) > omega * abs(delta)) -omega * delta else speed
        val b = v + omega * delta
        val k = exp(-omega * dt)
        value = to + (delta + b * dt) * k
        speed = (v - omega * b * dt) * k
        return value
    }
}

class Motion(private val event: (String) -> Unit = {}) {
    @Volatile var profile = OpeningProfile()
    @Volatile var openingDuration = 500_000_000L
    internal var stats: AnimationStats? = null

    private class Track(
        val task: Int,
        val phase: Phase,
        val screen: Pose,
        var start: Long,
        val origin: Pose,
        val speed: Pose,
        var duration: Float,
        val first: Pose,
    ) {
        var last = start
        var pose = origin
        var velocity = speed
        var lastProgress = 0f
        var waitingForDraw = false
        var firstProgress = 0f
        var primedAt = Long.MIN_VALUE
        var heldEnd = false
        var expectedEnd = Long.MIN_VALUE

        fun openProgress() = OpeningCurve.fromFirstFrame(lastProgress, firstProgress)

        var gesture = 0L
        var cancelled = false
        var fromLive = false
        var opening: OpeningMotion? = null
        var returning: WidgetReturn? = null
        var homeTile: Pose? = null
        val width = Spring(origin.w, speed.w)
        val height = Spring(origin.h, speed.h)
        val radius = Spring(origin.radius, speed.radius)
        // A wide widget can cover the screen while its task is still transparent.
        val takeoff = 1f - smooth(origin.alpha)

        fun drag(native: Pose, dt: Float, elapsed: Float): Pose {
            val held = smooth((elapsed - .080f) / .095f)
            val engage = 1f - takeoff * (1f - held)
            val goal = if (engage == 1f) native else origin.mix(native, engage)
            val closing = goal.w < pose.w
            val response = if (closing) 42f else 8f
            val omega = response + (64f - response) * smooth((elapsed - .072f) / .110f)
            val t = smooth(elapsed / .18f)
            val follow = min(1f, origin.w / first.w)
            val inertia = elapsed * exp(-46f * elapsed)
            val x = origin.x + speed.x * inertia + (native.x - first.x) * follow
            val y = origin.y + speed.y * inertia + (native.y - first.y) * follow
            val alpha = origin.alpha + speed.alpha * inertia
            return Pose(
                origin.x + (x - origin.x + (native.x - x) * t) * engage,
                origin.y + (y - origin.y + (native.y - y) * t) * engage,
                width.advance(goal.w, dt, omega),
                height.advance(goal.h, dt, omega),
                radius.advance(goal.radius, dt, 36f),
                alpha + (goal.alpha - alpha) * smooth(elapsed / .085f),
            )
        }
    }

    private val owners = WeakHashMap<Any, Track>()
    private var current: Track? = null
    private var gesture = 0L
    private var gestureStart = Long.MIN_VALUE

    // A simulator replacement alone cannot interrupt Home.
    @Synchronized
    fun beginGesture(now: Long) {
        gesture++
        gestureStart = now
    }

    @Synchronized
    fun reset() {
        owners.clear()
        current = null
        gestureStart = Long.MIN_VALUE
    }

    @Synchronized fun owns(owner: Any): Boolean = current != null && owners[owner] === current

    @Synchronized
    fun reopenProgress(owner: Any): Float? {
        val tr = current ?: return null
        if (tr.opening == null || owners[owner] !== tr) return null
        return tr.openProgress()
    }

    @JvmOverloads
    @Synchronized
    fun preview(
        owner: Any,
        task: Int,
        screen: Pose,
        tile: Pose,
        now: Long,
        widget: Boolean = false,
    ): Pose? {
        val tr = current
        if (tr != null && owners[owner] === tr && tr.task == task && tr.phase == Phase.OPEN)
            return tr.pose
        val shown = frame(owner, task, Phase.OPEN, screen, tile, now, 0f, widget)
        if (owns(owner)) current?.waitingForDraw = true
        return shown
    }

    // Cold starts can wait for their first frame.
    @Synchronized
    fun resumePreview(owner: Any, now: Long): Pose? {
        val tr = current ?: return null
        if (
            tr.phase != Phase.OPEN ||
                owners[owner] !== tr ||
                tr.lastProgress != 0f ||
                !tr.waitingForDraw ||
                now - tr.start !in 0L..500_000_000L
        )
            return null
        tr.last = now
        return tr.pose
    }

    @Synchronized
    fun opening(task: Int, now: Long): Pose? {
        val tr = current ?: return null
        if (tr.task != task || tr.phase != Phase.OPEN) return null
        if (!tr.fromLive && tr.pose.w >= tr.screen.w * .99f && tr.pose.h >= tr.screen.h * .99f)
            return null
        return tr.pose.takeIf {
            now - tr.last in 0L..POSE_HOLD_NS || now - tr.primedAt in 0L..400_000_000L
        }
    }

    // Only a submitted handoff can extend the lifetime of a pose. A lookup never stalls OPEN.
    @Synchronized
    fun primed(task: Int, pose: Pose, now: Long) {
        val tr = current ?: return
        if (tr.task == task && tr.phase == Phase.OPEN && tr.pose === pose) tr.primedAt = now
    }

    @Synchronized
    fun returnWidget(task: Int, now: Long): WidgetReturn? {
        val tr = current ?: return null
        if (
            task != tr.task ||
                tr.phase != Phase.OPEN ||
                tr.fromLive ||
                now - tr.last !in 0L..POSE_HOLD_NS ||
                tr.pose.alpha > .32f ||
                tr.first.alpha > .01f ||
                tr.first.w > tr.pose.w + 1f ||
                tr.first.h > tr.pose.h + 1f
        )
            return null
        return WidgetReturn(tr.pose, tr.first, now).also { tr.returning = it }
    }

    @Synchronized
    fun dragStart(owner: Any, task: Int, now: Long): Pose? {
        val tr = current ?: return null
        return tr.pose.takeIf {
            owners[owner] === tr &&
                tr.task == task &&
                tr.phase == Phase.DRAG &&
                tr.duration > 0f &&
                now - tr.last in 0L..70_000_000L
        }
    }

    private fun Track.canReopen(liveProxy: Boolean = false) =
        phase == Phase.HOME &&
            (liveProxy || lastProgress < 1f) &&
            (pose.w < screen.w * .995f || pose.h < screen.h * .995f)

    private fun reversible(now: Long, liveProxy: Boolean = false) = current?.takeIf {
        it.canReopen(liveProxy) && !it.cancelled && now - it.last in 0L..75_000_000L
    }

    // Quickstep can still own the tap after the final HOME frame.
    @Synchronized
    fun canReverse(owner: Any, task: Int, now: Long): Boolean {
        val tr = reversible(now, liveProxy = true) ?: return false
        return owners[owner] === tr && tr.task == task
    }

    @JvmOverloads
    @Synchronized
    fun reverse(
        now: Long,
        durationScale: Float = 1f,
        widget: Boolean = false,
        tileWidth: Float = 0f,
    ): ReopenPath? = reversible(now)?.path(now, durationScale, widget, tileWidth)

    // DOWN already passed canReverse(). The window can reach the icon before UP.
    @Synchronized
    fun reverseTap(
        owner: Any,
        task: Int,
        now: Long,
        durationScale: Float,
        widget: Boolean,
        tileWidth: Float,
    ): ReopenPath? {
        val tr = current ?: return null
        if (
            owners[owner] !== tr ||
                tr.task != task ||
                tr.cancelled ||
                now < tr.last ||
                !tr.canReopen(liveProxy = true)
        )
            return null
        return tr.path(now, durationScale, widget, tileWidth)
    }

    private fun Track.path(
        now: Long,
        scale: Float,
        widget: Boolean,
        tileWidth: Float,
    ): ReopenPath? {
        if (!scale.isFinite() || scale <= 0f) return null
        val speed = if (now - last > 65_000_000L) Pose.ZERO else velocity
        return ReopenPath(
            task,
            pose,
            speed,
            screen,
            now,
            scale,
            this,
            widget,
            lastProgress,
            profile,
            tileWidth,
        )
    }

    @JvmOverloads
    @Synchronized
    fun interrupt(timeline: ReopenTimeline, now: Long = timeline.lastTime) {
        val path = timeline.path
        val pose = timeline.submitted ?: path.origin
        val last = timeline.lastTime.coerceAtLeast(path.start)
        val velocity = if (now - last > 65_000_000L) Pose.ZERO else timeline.velocity(pose)
        interrupt(path, maxOf(last, now), pose, velocity)
    }

    @Synchronized
    fun interrupt(path: ReopenPath, now: Long) {
        val pose = path.at(now)
        interrupt(path, now, pose, path.velocityAt(now, pose))
    }

    private fun interrupt(path: ReopenPath, now: Long, pose: Pose, velocity: Pose) {
        val old = current ?: return
        if (old !== path.source) return
        // The next callback creates a track in its own phase. Drop links to the replaced track.
        for (owner in owners.keys.filter { owners[it] === old }) owners.remove(owner)
        current =
            Track(path.task, Phase.OPEN, path.screen, now, pose, velocity, 0f, pose).also {
                it.fromLive = true
                it.gesture = gesture
            }
        event("LIVE -> gesture")
    }

    @Synchronized
    fun complete(path: ReopenPath) {
        if (current === path.source) detach(current)
    }

    private fun detach(track: Track?) {
        if (track == null) return
        for (owner in owners.keys.filter { owners[it] === track }) owners.remove(owner)
        if (current === track) current = null
    }

    @Synchronized
    fun beforeCancel(owner: Any, now: Long) {
        if (owns(owner)) beforeCancel(now)
    }

    @Synchronized
    fun beforeCancel(now: Long) {
        current?.takeIf { it.phase == Phase.HOME && now >= it.last }?.cancelled = true
    }

    @JvmOverloads
    @Synchronized
    fun frame(
        owner: Any,
        task: Int,
        phase: Phase,
        screen: Pose,
        native: Pose,
        now: Long,
        progress: Float = 0f,
        widget: Boolean = false,
    ): Pose? {
        if (
            task < 0 ||
                !progress.isFinite() ||
                !native.valid() ||
                !screen.valid() ||
                screen.w >= screen.h
        )
            return null
        var tr = owners[owner]
        if (tr?.cancelled == true && now - tr.last > POSE_HOLD_NS) {
            if (owners[owner] === tr) owners.remove(owner)
            tr = null
        }
        current?.takeIf { it.cancelled && now - it.last > POSE_HOLD_NS }?.let(::detach)
        val old = current
        val same = old?.takeIf { it.task == task && it.screen == screen }
        val primed = same != null && now - same.primedAt in 0L..400_000_000L
        val recent = same?.takeIf { primed || now - it.last in 0L..POSE_HOLD_NS }
        val fresh =
            phase == Phase.DRAG && old?.gesture != gesture && now - gestureStart in 0L..500_000_000L

        if (
            old != null &&
                old.task != task &&
                old.phase == Phase.OPEN &&
                phase != Phase.OPEN &&
                !fresh &&
                now - old.last in 0L..185_000_000L
        )
            return null
        if (phase == Phase.DRAG && recent?.phase == Phase.HOME && !fresh) return recent.pose
        // Mirror late simulator updates until a new gesture takes over.
        if (
            phase == Phase.DRAG &&
                same?.phase == Phase.OPEN &&
                !fresh &&
                !primed &&
                !same.fromLive &&
                (same.opening != null || tr != null) &&
                (recent != null || (same.waitingForDraw && now - same.start in 0L..500_000_000L))
        )
            return same.pose
        if (phase == Phase.DRAG && recent?.phase == Phase.DRAG && fresh) {
            recent.gesture = gesture
            owners[owner] = recent
            tr = recent
        }
        if (
            phase == Phase.DRAG &&
                ((fresh && recent?.phase != Phase.DRAG) ||
                    same?.phase == Phase.OPEN ||
                    (recent == null && tr != null && now - tr.last > 170_000_000L))
        )
            tr = null
        if (tr != null && tr !== old) {
            if (recent != null) return if (tr.task == task) recent.pose else null
            if (owners[owner] === tr) owners.remove(owner)
            tr = null
        }
        if (tr != null && (tr.task != task || tr.screen != screen || tr.phase != phase)) return null
        if (tr == null && phase == Phase.DRAG && recent?.phase == Phase.DRAG && !fresh) {
            tr = recent
            owners[owner] = recent
            event("DRAG -> DRAG")
        }
        if (tr == null) {
            val prev = recent
            val duration =
                when {
                    prev == null -> 0f
                    phase == Phase.OPEN && (prev.canReopen() || prev.fromLive) && progress < .35f ->
                        1f
                    phase != Phase.OPEN &&
                        prev.phase == Phase.OPEN &&
                        (primed ||
                            prev.fromLive ||
                            prev.pose.w < screen.w * .98f ||
                            prev.pose.h < screen.h * .97f) -> if (phase == Phase.DRAG) .26f else 1f
                    phase == Phase.DRAG && prev.phase == Phase.HOME && fresh -> .26f
                    phase == Phase.HOME && prev.phase == Phase.DRAG && prev.duration > 0 -> 1f
                    else -> 0f
                }
            val active = duration > 0 && prev != null
            tr =
                Track(
                    task,
                    phase,
                    screen,
                    now,
                    if (active) prev!!.pose else native,
                    if (active) prev!!.velocity else Pose.ZERO,
                    duration,
                    native,
                )
            tr.gesture = gesture
            if (active && phase == Phase.OPEN)
                tr.opening = OpeningMotion(tr.origin, tr.speed, screen, profile, widget, native.w)
            if (active && phase == Phase.DRAG && prev?.phase == Phase.OPEN)
                tr.returning = prev.returning
            if (
                active &&
                    phase == Phase.HOME &&
                    prev?.phase == Phase.DRAG &&
                    now - prev.start in 0L..115_000_000L &&
                    prev.pose.alpha <= .35f
            )
                tr.homeTile = prev.returning?.tile
            tr.firstProgress = progress
            owners[owner] = tr
            if (old?.phase == Phase.OPEN && !old.fromLive) stats?.finish(old, now, "to_$phase")
            current = tr
            if (phase == Phase.OPEN) {
                tr.expectedEnd = now + (openingDuration * (1.0 - progress)).toLong()
                stats?.start(tr, if (widget) "WIDGET" else "OPEN", now)
            }
            if (active) event("${prev!!.phase} -> $phase")
        } else if (tr.waitingForDraw && now >= tr.last) {
            tr.waitingForDraw = false
            if (now - tr.start <= 500_000_000L && progress < .995f) {
                tr.start = now
                tr.last = now
                tr.firstProgress = progress
                tr.expectedEnd = now + (openingDuration * (1.0 - progress)).toLong()
            } else if (progress < .99f) tr.duration = 0f
        }
        if (now < tr.last) return tr.pose
        if (tr.cancelled) return tr.pose.takeIf { now - tr.last <= POSE_HOLD_NS }
        if (phase == Phase.OPEN) {
            stats?.frame(tr, now)
            // Cancellation can deliver Animator.end() late, after a slow frame.
            if (
                progress >= .99f &&
                    now < tr.expectedEnd &&
                    (tr.pose.w < screen.w * .97f || tr.pose.h < screen.h * .97f) &&
                    native.w > screen.w * .99f &&
                    native.h > screen.h * .99f
            ) {
                if (!tr.heldEnd) {
                    tr.heldEnd = true
                    tr.last = now
                    stats?.mark(tr, "early_end")
                }
                return tr.pose
            }
            tr.primedAt = Long.MIN_VALUE
            if (progress >= .999f) stats?.finish(tr, now, "fullscreen")
        }
        val dt = (now - tr.last) * 1e-9f
        tr.lastProgress = progress
        val elapsed = (now - tr.start) * 1e-9f
        val finished =
            when (phase) {
                Phase.OPEN -> progress >= .99f
                Phase.HOME -> progress >= .995f || elapsed >= tr.duration
                Phase.DRAG -> elapsed >= tr.duration
            }
        if ((dt > .145f && phase != Phase.OPEN) || finished) tr.duration = 0f
        val moved =
            if (tr.duration == 0f) null
            else if (elapsed == 0f) tr.origin
            else {
                if (phase == Phase.OPEN) {
                    tr.opening?.sample(tr.openProgress(), elapsed)
                } else
                    if (phase == Phase.DRAG) {
                            tr.drag(native, dt, elapsed)
                        } else {
                            val remaining = (1 - progress).coerceIn(0f, 1f)
                            val start = tr.origin
                            val first = tr.first
                            var home =
                                Pose(
                                    native.x + (start.x - first.x) * remaining,
                                    native.y + (start.y - first.y) * remaining,
                                    native.w + (start.w - first.w) * remaining,
                                    native.h + (start.h - first.h) * remaining,
                                    native.radius + (start.radius - first.radius) * remaining,
                                    native.alpha + (start.alpha - first.alpha) * remaining,
                                )
                            tr.homeTile?.let { tile ->
                                home =
                                    home.copy(
                                        x = tile.x + (tr.origin.x - tile.x) * remaining,
                                        y = tile.y + (tr.origin.y - tile.y) * remaining,
                                    )
                            }
                            // Never increase app opacity on the way Home.
                            if (tr.first.alpha > tr.origin.alpha)
                                home.copy(
                                    alpha =
                                        tr.origin.alpha *
                                            (native.alpha / tr.first.alpha).coerceIn(0f, 1f)
                                )
                            else home
                        }
                        .bounded(screen)
            }
        val outer =
            if (phase == Phase.DRAG && moved != null)
                tr.returning?.drag(moved, now, elapsed) ?: moved
            else moved
        // Preserve the visible crop on the first swipe after reopening.
        val prior = tr.origin.content
        val adjusted =
            if (phase != Phase.OPEN && outer != null && prior != null && elapsed < .12f) {
                val t = smooth(elapsed / .12f)
                outer.copy(content = prior.mix(WindowContent.cover(outer, screen.w, screen.h), t))
            } else outer
        val shown = adjusted ?: native
        if (phase == Phase.DRAG && adjusted != null) {
            if (dt in 0.002f..0.065f) tr.velocity = (shown - tr.pose) * (1f / dt)
            tr.velocity =
                tr.velocity.copy(w = tr.width.speed, h = tr.height.speed, radius = tr.radius.speed)
        } else if (dt in 0.002f..0.065f) {
            val cap = screen.h * 5
            fun blend(speed: Float, delta: Float, limit: Float = cap) =
                speed + ((delta / dt).coerceIn(-limit, limit) - speed) * .65f
            val v = tr.velocity
            val p = tr.pose
            tr.velocity =
                Pose(
                    blend(v.x, shown.x - p.x),
                    blend(v.y, shown.y - p.y),
                    blend(v.w, shown.w - p.w),
                    blend(v.h, shown.h - p.h),
                    blend(v.radius, shown.radius - p.radius),
                    blend(v.alpha, shown.alpha - p.alpha, 20f),
                )
        } else if (dt > .065f) tr.velocity = Pose.ZERO
        tr.last = now
        tr.pose = shown
        return adjusted
    }
}

class ReopenPath
internal constructor(
    val task: Int,
    val origin: Pose,
    private val speed: Pose,
    val screen: Pose,
    start: Long,
    durationScale: Float,
    internal val source: Any,
    widget: Boolean,
    private val homeProgress: Float,
    private val profile: OpeningProfile,
    tileWidth: Float,
) {
    private val opening = OpeningMotion(origin, speed, screen, profile, widget, tileWidth)
    var start = start
        private set

    internal fun alignFirstFrame(time: Long) {
        start = maxOf(time, start)
    }

    // Quickstep uses a fixed 500 ms clock.
    val duration = (500_000_000.0 * durationScale).toLong().coerceAtLeast(1L)
    val resumeAt
        get() = start + duration + 15_000_000L

    private fun elapsed(now: Long) = (now - start).coerceIn(0L, duration)

    fun playbackFraction(now: Long): Float {
        val t = elapsed(now).toFloat() / duration
        return homeProgress.coerceIn(0f, 1f) * (1f - profile.emphasized.value(t))
    }

    fun at(now: Long): Pose {
        val elapsed = elapsed(now)
        val t = elapsed.toFloat() / duration
        return opening.sample(t, elapsed * 1e-9f)
    }

    internal fun velocityAt(now: Long, pose: Pose): Pose {
        val dt = minOf(elapsed(now), 8_000_000L)
        if (dt == 0L) return speed
        return (pose - at(now - dt)) * (1e9f / dt)
    }
}
