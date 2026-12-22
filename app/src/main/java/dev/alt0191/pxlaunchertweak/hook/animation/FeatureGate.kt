package dev.alt0191.pxlaunchertweak.hook.animation

import dev.alt0191.pxlaunchertweak.HookGroup

internal class FeatureGate(val group: HookGroup) {
    @Volatile private var available = true
    @Volatile private var retryAt = 0L

    fun unavailable() {
        available = false
    }

    fun failed(now: Long) {
        retryAt = now + RETRY_DELAY_NS
    }

    fun allowed(now: Long) = available && (retryAt == 0L || now >= retryAt)

    fun ready() = allowed(System.nanoTime())

    private companion object {
        // A deterministic failure should not re-enter recovery on every gesture.
        const val RETRY_DELAY_NS = 20L * 60L * 1_000_000_000L
    }
}
