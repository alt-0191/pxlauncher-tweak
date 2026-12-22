package dev.alt0191.pxlaunchertweak.hook

import android.util.Log
import dev.alt0191.pxlaunchertweak.BuildConfig

internal object FrameLog {
    private const val TAG = "PixelFrames"
    val enabled
        get() = BuildConfig.DEBUG && Log.isLoggable(TAG, Log.DEBUG)

    fun write(message: String) {
        Log.d(TAG, message)
    }
}
