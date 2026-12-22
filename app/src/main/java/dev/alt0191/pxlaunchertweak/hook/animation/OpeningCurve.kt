package dev.alt0191.pxlaunchertweak.hook.animation

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

fun interface Easing {
    fun value(t: Float): Float
}

// Fallback curves; launcher interpolators replace these at runtime.
class OpeningProfile
@JvmOverloads
constructor(
    val iconCrop: Float = 0f,
    val horizontal: Easing = Easing(OpeningCurve::horizontal),
    val emphasized: Easing = Easing(OpeningCurve::fraction),
)

object OpeningCurve {
    private fun cubic(t: Float, a: Float, b: Float, c: Float, d: Float): Float {
        val s = 1f - t
        return s * s * s * a + 3f * s * t * (s * b + t * c) + t * t * t * d
    }

    fun fraction(progress: Float) = path(progress, false)

    fun horizontal(progress: Float) = path(progress, true)

    private fun path(progress: Float, horizontal: Boolean): Float {
        if (progress <= 0f) return 0f
        if (progress >= 1f) return 1f
        val early = progress < (if (horizontal) .1667f else 1f / 6f)
        var lo = 0f
        var hi = 1f
        repeat(15) {
            val u = (lo + hi) * .5f
            val x =
                when {
                    horizontal && early -> cubic(u, 0f, .1217f, .15f, .1667f)
                    horizontal -> cubic(u, .1667f, .1834f, .1667f, 1f)
                    early -> cubic(u, 0f, .05f, 2f / 15f, 1f / 6f)
                    else -> cubic(u, 1f / 6f, 5f / 24f, .25f, 1f)
                }
            if (x < progress) lo = u else hi = u
        }
        val u = (lo + hi) * .5f
        if (horizontal)
            return if (early) cubic(u, 0f, .0462f, .4686f, .66f) else cubic(u, .66f, .8878f, 1f, 1f)
        return if (early) cubic(u, 0f, 0f, .06f, .4f) else cubic(u, .4f, .82f, 1f, 1f)
    }

    internal fun fadeStart(widget: Boolean) = if (widget) 62f / 500f else 25f / 500f

    fun fade(progress: Float, widget: Boolean): Float =
        ((progress - fadeStart(widget)) / (if (widget) 62f / 500f else 50f / 500f)).coerceIn(0f, 1f)

    fun fromFirstFrame(raw: Float, first: Float): Float {
        if (first <= 0f) return raw
        if (raw >= 1f) return 1f
        if (raw <= first) return 0f
        val elapsed = raw - first
        val remaining = 1f - first
        val tail = min(.4f, remaining * .5f)
        return elapsed + first * smooth((elapsed - tail) / (remaining - tail))
    }
}

class OpeningMotion(
    private val origin: Pose,
    private val speed: Pose,
    private val screen: Pose,
    private val profile: OpeningProfile,
    private val widget: Boolean,
    tileWidth: Float,
) {
    private val initial = origin.content ?: WindowContent.cover(origin, screen.w, screen.h)
    private val visible = smooth(origin.alpha)
    // A hidden task can switch crops before fading in.
    private val blendUntil = OpeningCurve.fadeStart(widget) * (1f - visible) + TURN * visible
    private val cropWidth: Float
    private val cropHeight: Float
    private val iconRadius: Float
    private val radiusOffset: Float

    init {
        val tile = tileWidth.takeIf { it > 0f && it < screen.w } ?: origin.w
        val q = ((origin.w - tile) / max(1f, screen.w - tile)).coerceIn(0f, 1f)
        val size = profile.iconCrop.takeIf { it > 0f && it <= screen.w } ?: screen.w
        val ideal = size + (screen.w - size) * q
        val current = origin.w / initial.scaleX
        val limit = min(screen.w, screen.h * origin.w / origin.h)
        cropWidth = (ideal + (current - ideal) * visible).coerceIn(origin.w, max(origin.w, limit))
        cropHeight = cropWidth * origin.h / origin.w
        iconRadius = size * .5f + (screen.radius - size * .5f) * q
        radiusOffset = origin.radius - iconRadius * origin.w / cropWidth
    }

    fun sample(progress: Float, seconds: Float): Pose {
        if (progress <= 0f) return origin
        if (progress >= 1f) return screen
        val turn = 1f - smooth(progress / TURN)
        val decay = exp(-85f * seconds) * turn
        val carry = seconds * decay
        val q = profile.emphasized.value(progress)
        val x = profile.horizontal.value(progress) - progress * (.0462f / .1217f) * decay
        val width = origin.w + (screen.w - origin.w) * q
        val cw = cropWidth + (screen.w - cropWidth) * q
        val ch = cropHeight + (screen.h - cropHeight) * q
        val height = if (widget) origin.h + (screen.h - origin.h) * q else width * ch / cw
        // Widgets use screen radii.
        val radius =
            if (widget || profile.iconCrop <= 0f || screen.radius <= 0f) {
                (origin.radius + (screen.radius - origin.radius) * q + speed.radius * carry)
                    .coerceIn(
                        minOf(origin.radius, screen.radius),
                        maxOf(origin.radius, screen.radius),
                    )
            } else {
                val local = iconRadius + (screen.radius - iconRadius) * q
                (local * width / cw + radiusOffset * (1f - q) + speed.radius * carry).coerceAtLeast(
                    minOf(origin.radius, screen.radius)
                )
            }
        val fade = OpeningCurve.fade(progress, widget)
        val pose =
            Pose(
                    origin.x + (screen.x - origin.x) * x + speed.x * carry,
                    origin.y + (screen.y - origin.y) * q + speed.y * carry,
                    width + speed.w * carry,
                    height + speed.h * carry,
                    radius,
                    origin.alpha + (1f - origin.alpha) * fade + speed.alpha * carry,
                )
                .bounded(screen)
        val scale = max(pose.w / (if (widget) screen.w else cw), pose.h / screen.h)
        val content =
            WindowContent(
                scale,
                scale,
                screen.w * .5f,
                if (widget) pose.h / (2f * scale) else screen.h * .5f,
            )
        return pose.copy(content = initial.mix(content, smooth(progress / blendUntil)))
    }

    private companion object {
        const val TURN = .16f
    }
}
