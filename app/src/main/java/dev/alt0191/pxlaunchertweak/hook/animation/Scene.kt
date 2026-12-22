package dev.alt0191.pxlaunchertweak.hook.animation

import kotlin.math.abs
import kotlin.math.roundToInt

class Scene(task: Int, private val screen: Pose, tile: Pose, fromHome: Boolean) {
    var task = task
        private set

    private var source = tile
    private val initial = if (fromHome) 0f else 1f
    private val zoom = Spring(initial)
    private val fade = Spring(initial)
    private val focus = Spring(initial)
    private var last = -1L
    private var drag = -1L
    private var interrupted = false
    private var overview = 0f
    private var startOverview = 0f
    private var startCards = 0f
    private var release = -1L
    var recentsAlpha = 1f
        private set

    private var amount = initial
    var phase = if (fromHome) Phase.OPEN else Phase.HOME
        private set

    private var updated = 0L
    var scale = 1f - .15f * initial
        private set

    var alpha = 1f - initial
        private set

    var blur = initial
        private set

    var depth = .3f * initial
        private set

    fun inherit(nativeScale: Float, nativeAlpha: Float, nativeDepth: Float, pose: Pose) {
        var nextScale = nativeScale.coerceIn(.85f, 1f)
        var nextAlpha = nativeAlpha.coerceIn(0f, 1f)
        var nextDepth = nativeDepth.coerceIn(0f, .3f)
        val progress = fraction(pose)
        val expectedAlpha = 1f - smooth((progress - .16f) / .84f)
        // Overview can hide the workspace before this takeover draws a frame.
        if (nextAlpha < .05f && expectedAlpha > .15f) {
            nextScale = 1f - .15f * progress
            nextAlpha = expectedAlpha
            nextDepth = .3f * smooth(progress)
        }
        scale = nextScale
        alpha = nextAlpha
        depth = nextDepth
        blur = depth / .3f
        zoom.reset((1f - scale) / .15f)
        fade.reset(1f - alpha)
        focus.reset(blur)
    }

    // Carry desktop state over to the next task.
    fun retarget(next: Int, bounds: Pose, tile: Pose, now: Long): Boolean {
        if (
            next < 0 ||
                next == task ||
                bounds != screen ||
                phase == Phase.DRAG ||
                !tile.valid() ||
                tile.w >= screen.w ||
                tile.h >= screen.h ||
                now < updated ||
                finished(now)
        )
            return false
        task = next
        source = tile
        last = -1L
        update(Phase.OPEN, tile, now)
        return true
    }

    fun update(stage: Phase, pose: Pose, now: Long) {
        if (stage != phase) {
            // Follow the new target instead of carrying momentum away from it.
            zoom.halt()
            fade.halt()
            focus.halt()
        }
        if (stage != phase && stage == Phase.DRAG) {
            startOverview = overview
            startCards = if (interrupted) recentsAlpha else 0f
            if (phase == Phase.OPEN) interrupted = true
            drag = now
            release = -1L
        } else if (stage != phase && phase == Phase.DRAG) {
            startOverview = overview
            startCards = recentsAlpha
            drag = -1L
            release = now
        }
        phase = stage
        updated = now
        amount = fraction(pose)
    }

    private fun fraction(pose: Pose): Float {
        val dx = (screen.w - source.w) / screen.w
        val dy = (screen.h - source.h) / screen.h
        val x = (pose.w - source.w) / screen.w
        val y = (pose.h - source.h) / screen.h
        return ((dx * x + dy * y) / (dx * dx + dy * dy).coerceAtLeast(.0001f)).coerceIn(0f, 1f)
    }

    fun settleHome(now: Long) {
        if (phase == Phase.HOME) {
            amount = 0f
            updated = now
        }
    }

    fun sample(now: Long) {
        if (last >= now) return
        val dt = if (last < 0L) 0f else (now - last) * 1e-9f
        last = now
        if (drag >= 0) {
            val elapsed = (now - drag) * 1e-9f
            overview = startOverview + (1f - startOverview) * smooth((elapsed - .085f) / .115f)
            recentsAlpha =
                if (!interrupted) 1f
                else startCards + (1f - startCards) * smooth((elapsed - .11f) / .09f)
        } else if (release >= 0) {
            val remaining = 1f - smooth((now - release) * 1e-9f / .135f)
            overview = startOverview * remaining
            if (interrupted) recentsAlpha = startCards * remaining
        }
        val p = if (drag >= 0) amount + (1f - amount) * overview else amount
        val z = zoom.advance(p, dt, 44f).coerceIn(0f, 1f)
        scale = 1f - .15f * z
        alpha = 1f - fade.advance(smooth((p - .16f) / .84f), dt, 51f).coerceIn(0f, 1f)
        blur = focus.advance(smooth(p), dt, 37f).coerceIn(0f, 1f)
        depth = .3f * blur + .4f * overview
    }

    fun finished(now: Long): Boolean =
        now - updated > 185_000_000L || (drag >= 0 && now - drag >= 340_000_000L)

    fun returningHome() = phase == Phase.HOME && alpha > .99f && scale > .99f

    fun waitingForTail(now: Long, residual: Boolean) =
        returningHome() && residual && now - updated in 185_000_000L..1_600_000_000L

    companion object {
        fun blurIndex(alpha: Float, blur: Float, allowed: Boolean) =
            if (alpha > .01f && allowed) (blur * 24).roundToInt() else 0

        fun residualScale(value: Float) = value in .96f..1.04f && abs(1f - value) > .0001f

        fun residual(x: Float, y: Float, alpha: Float, dx: Float, dy: Float) =
            residualScale(x) ||
                residualScale(y) ||
                alpha in 0.96f..0.998f ||
                abs(dx) in .25f..24f ||
                abs(dy) in .25f..24f
    }
}
