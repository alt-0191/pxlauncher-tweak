package dev.alt0191.pxlaunchertweak.hook.icons

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.createBitmap
import dev.alt0191.pxlaunchertweak.prefs.Algorithm
import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal object IconEngine {
    internal data class Masks(val light: Bitmap, val inverted: Bitmap)

    fun hasMonochrome(icon: Drawable) = icon is AdaptiveIconDrawable && icon.monochrome != null

    fun solve(icon: Drawable, algorithm: Algorithm, size: Int): Bitmap? {
        if (size !in 48..512 || hasMonochrome(icon)) return null
        val result = IconMask.create(size, rasterize(icon, size), algorithm) ?: return null
        return fit(bitmap(result.alpha, size), result.scale, size)
    }

    fun solveInverted(icon: Drawable, algorithm: Algorithm, size: Int): Bitmap? {
        if (size !in 48..512 || hasMonochrome(icon)) return null
        val result = IconMask.createInverted(size, rasterize(icon, size), algorithm) ?: return null
        return fit(bitmap(result.inverted, size), result.scale, size)
    }

    fun solveMasks(icon: Drawable, algorithm: Algorithm, size: Int): Masks? {
        if (size !in 48..512 || hasMonochrome(icon)) return null
        val result = IconMask.createInverted(size, rasterize(icon, size), algorithm) ?: return null
        val light = fit(bitmap(result.alpha, size), result.scale, size)
        val inverted = fit(bitmap(result.inverted, size), result.scale, size)
        return Masks(light, inverted)
    }

    private fun bitmap(alpha: ByteArray, size: Int): Bitmap {
        val mask = createBitmap(size, size, Bitmap.Config.ALPHA_8)
        val stride = mask.rowBytes
        val bytes =
            if (stride == size) alpha
            else
                ByteArray(stride * size).also { padded ->
                    for (y in 0 until size) alpha.copyInto(
                        padded,
                        y * stride,
                        y * size,
                        (y + 1) * size,
                    )
                }
        mask.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return mask
    }

    private fun fit(mask: Bitmap, scale: Float, size: Int): Bitmap {
        if (scale >= 1f) return mask
        val pad = size * (1f - scale) / 2
        val bounds = RectF(pad, pad, size - pad, size - pad)
        val fitted = createBitmap(size, size, Bitmap.Config.ALPHA_8)
        Canvas(fitted).drawBitmap(mask, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
        return fitted
    }

    private fun rasterize(icon: Drawable, size: Int): IntArray {
        val image = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(image)
        fun draw(layer: Drawable?, dx: Int, dy: Int) {
            if (layer == null) return
            val old = Rect(layer.bounds)
            try {
                layer.setBounds(-dx, -dy, size + dx, size + dy)
                layer.draw(canvas)
            } finally {
                layer.bounds = old
            }
        }
        if (icon is AdaptiveIconDrawable) {
            val inset = (size * AdaptiveIconDrawable.getExtraInsetFraction()).roundToInt()
            draw(icon.background, inset, inset)
            draw(icon.foreground, inset, inset)
        } else {
            val w = icon.intrinsicWidth
            val h = icon.intrinsicHeight
            val short = minOf(w, h)
            val scale = if (short > 0) size.toFloat() / short else 0f
            draw(
                icon,
                ((w - short) * scale / 2).roundToInt(),
                ((h - short) * scale / 2).roundToInt(),
            )
        }
        return IntArray(size * size).also { image.getPixels(it, 0, size, 0, 0, size, size) }
    }
}
