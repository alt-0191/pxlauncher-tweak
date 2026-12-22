package dev.alt0191.pxlaunchertweak.hook.animation

// Frames are measured at the launcher callback, not at display scanout.
internal class AnimationStats {
    private class Run(val owner: Any, val kind: String, val start: Long) {
        var last = start
        var frames = 0
        var gap = 0L
        var note: String? = null

        fun line(now: Long, reason: String): String {
            val ms = (now - start).coerceAtLeast(0L) / 1_000_000L
            return "[$kind] $reason elapsed=${ms}ms frames=$frames maxGap=${gap/1_000_000L}ms" +
                (note?.let { " event=$it" } ?: "")
        }
    }

    private val history = ArrayDeque<String>()
    private var current: Run? = null

    @Synchronized
    fun start(owner: Any, kind: String, now: Long) {
        current?.let { finish(it.owner, it.last, "replaced") }
        current = Run(owner, kind, now)
    }

    @Synchronized
    fun frame(owner: Any, now: Long) {
        val run = current ?: return
        if (run.owner !== owner || now < run.last) return
        if (run.frames != 0 && now == run.last) return
        if (run.frames != 0) run.gap = maxOf(run.gap, now - run.last)
        run.last = now
        run.frames++
    }

    @Synchronized
    fun mark(owner: Any, note: String) {
        if (current?.owner === owner) current?.note = note
    }

    @Synchronized
    fun finish(owner: Any, now: Long, reason: String) {
        val run = current ?: return
        if (run.owner !== owner) return
        if (history.size >= 8) history.removeLast()
        history.addFirst(run.line(now, reason))
        current = null
    }

    @Synchronized
    fun snapshot(): List<String> = buildList {
        current?.let { add(it.line(it.last, "last_sample")) }
        addAll(history)
    }
}
