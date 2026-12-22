package dev.alt0191.pxlaunchertweak.hook.animation

// Only count frames after Quickstep submits them.
class ReopenTimeline(val path: ReopenPath) {
    var submitted: Pose? = null
        private set

    var lastTime = 0L
        private set

    private var previous: Pose? = null
    private var previousTime = 0L
    private var fullAt = Long.MAX_VALUE
    private val requestedAt = path.start
    private var started = false

    fun canDefer(
        now: Long,
        gestureStart: Long,
        toHome: Boolean,
        forced: Boolean,
        callback: Boolean,
    ) = !toHome && !forced && !callback && gestureStart <= requestedAt && (!started || running(now))

    fun beginFrame(time: Long): Long {
        if (!started) {
            started = true
            path.alignFirstFrame(time)
        }
        return time.coerceAtLeast(path.start)
    }

    fun record(time: Long, pose: Pose) {
        if (time < lastTime) return
        if (time > lastTime) {
            previous = submitted
            previousTime = lastTime
        }
        lastTime = time
        submitted = pose
        if (pose == path.screen && fullAt == Long.MAX_VALUE) fullAt = time
    }

    internal fun velocity(pose: Pose): Pose {
        val from = previous
        val dt = lastTime - previousTime
        if (from != null && dt in 2_000_000L..65_000_000L) return (pose - from) * (1e9f / dt)
        return path.velocityAt(lastTime, pose)
    }

    fun ready(time: Long) = time > fullAt && time >= path.resumeAt

    val deadline
        get() = path.resumeAt + 90_000_000L

    fun expired(time: Long) = time >= deadline

    fun running(time: Long) = !ready(time) && !expired(time)
}
