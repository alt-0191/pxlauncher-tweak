package dev.alt0191.pxlaunchertweak.hook.animation

import kotlin.math.max
import kotlin.math.roundToInt

// The source crop can differ from the screen rectangle.
data class WindowContent(val scaleX: Float, val scaleY: Float, val cx: Float, val cy: Float) {
    fun mix(next: WindowContent, p: Float): WindowContent {
        if (p <= 0f) return this
        if (p >= 1f) return next
        return WindowContent(
            scaleX + (next.scaleX - scaleX) * p,
            scaleY + (next.scaleY - scaleY) * p,
            cx + (next.cx - cx) * p,
            cy + (next.cy - cy) * p,
        )
    }

    fun resolve(pose: Pose, width: Int, height: Int): Placement {
        val x = max(scaleX, pose.w / width)
        val y = max(scaleY, pose.h / height)
        val sx = if (scaleX == scaleY) max(x, y) else x
        val sy = if (scaleX == scaleY) sx else y
        val w = (pose.w / sx).roundToInt().coerceIn(1, width)
        val h = (pose.h / sy).roundToInt().coerceIn(1, height)
        val left = (cx - w * .5f).roundToInt().coerceIn(0, width - w)
        val top = (cy - h * .5f).roundToInt().coerceIn(0, height - h)
        return Placement(
            left,
            top,
            w,
            h,
            sx,
            sy,
            pose.x - (left + w * .5f) * sx,
            pose.y - (top + h * .5f) * sy,
        )
    }

    companion object {
        fun cover(pose: Pose, w: Float, h: Float): WindowContent {
            val scale = max(pose.w / w, pose.h / h)
            return WindowContent(scale, scale, w * .5f, h * .5f)
        }
    }
}

data class Placement(
    val left: Int,
    val top: Int,
    val w: Int,
    val h: Int,
    val sx: Float,
    val sy: Float,
    val tx: Float,
    val ty: Float,
)
