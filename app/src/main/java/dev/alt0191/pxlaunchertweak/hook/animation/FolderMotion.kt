package dev.alt0191.pxlaunchertweak.hook.animation

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

// Rebuild clip spring values from spring coefficients.
data class FolderMotion(val value: Float, val velocity: Float) {
    fun reversalVelocity(goal: Float): Float {
        val limit = 2f * abs(goal - value)
        return (velocity * .2f).coerceIn(-limit, limit)
    }

    companion object {
        fun sample(
            fraction: Float,
            duration: Float,
            end: Float,
            a: Double,
            b: Double,
            beta: Double,
            gamma: Double,
        ): FolderMotion {
            if (fraction >= 1f) return FolderMotion(end, 0f)
            val t = (fraction * duration).toDouble()
            val x = cos(gamma * t)
            val y = sin(gamma * t)
            val decay = exp(-beta * t / 2)
            val distance = a * x + b * y
            val speed = gamma * (b * x - a * y) - beta * distance / 2
            return FolderMotion((end + decay * distance).toFloat(), (decay * speed).toFloat())
        }
    }
}
