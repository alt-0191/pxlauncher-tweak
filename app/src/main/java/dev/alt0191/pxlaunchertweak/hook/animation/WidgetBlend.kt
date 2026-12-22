package dev.alt0191.pxlaunchertweak.hook.animation

class WidgetBlend(
    private val start: Long,
    private val foreground: Float,
    private val fallback: Float,
    private val corners: Float,
) {
    fun layerOpacity(original: Float, taskAlpha: Float) =
        original * (1f - smooth((taskAlpha - .65f) / .35f))

    fun fraction(now: Long) = smooth((now - start) / 120_000_000f)

    fun foreground(t: Float, to: Float) = foreground + (to - foreground) * t

    fun fallback(t: Float, to: Float) = fallback + (to - fallback) * t

    fun corners(t: Float, to: Float) = corners + (to - corners) * t
}

class WidgetReturn(private val origin: Pose, val tile: Pose, private val start: Long) {
    fun at(now: Long): Pose {
        val progress = .78f * smooth((now - start) / 210_000_000f)
        return origin.mix(tile, progress).copy(alpha = origin.alpha)
    }

    fun drag(pose: Pose, now: Long, elapsed: Float): Pose {
        if (elapsed >= .175f) return pose
        val live = at(now)
        return live.mix(pose, smooth((elapsed - .060f) / .115f))
    }
}

class WidgetCorners(private val start: Float, private val end: Float) {
    fun progress(radius: Float, fallback: Float): Float {
        val range = end - start
        if (!range.isFinite() || kotlin.math.abs(range) < .01f || !radius.isFinite())
            return fallback
        return ((radius - start) / range).coerceIn(0f, 1f)
    }
}
