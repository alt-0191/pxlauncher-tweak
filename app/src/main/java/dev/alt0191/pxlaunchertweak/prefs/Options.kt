package dev.alt0191.pxlaunchertweak.prefs

enum class Algorithm(val code: String) {
    SMART("smart"),
    TONAL("tonal"),
    HIGH_CONTRAST("ink"),
}

// Exceptions flip the default for single packages.
data class Selection(
    val selectedByDefault: Boolean = true,
    val exceptions: Set<String> = emptySet(),
) {
    fun includes(pkg: String) = selectedByDefault != (pkg in exceptions)

    fun choose(pkg: String, include: Boolean) =
        copy(exceptions = if (include == selectedByDefault) exceptions - pkg else exceptions + pkg)
}

data class Options(
    val animations: Boolean = true,
    val icons: Boolean = false,
    val algorithm: Algorithm = Algorithm.SMART,
    val selection: Selection = Selection(),
    val inverted: Set<String> = emptySet(),
) {
    fun inverts(pkg: String) = pkg in inverted

    fun invert(pkg: String, enabled: Boolean) =
        copy(inverted = if (enabled) inverted + pkg else inverted - pkg)

    fun encode() =
        listOf(
                "3",
                bit(animations),
                bit(icons),
                algorithm.code,
                bit(selection.selectedByDefault),
                selection.exceptions.sorted().joinToString(","),
                inverted.sorted().joinToString(","),
            )
            .joinToString("/")

    companion object {
        private fun bit(enabled: Boolean) = if (enabled) "1" else "0"

        private val name = Regex("[a-zA-Z0-9_.]+")
        private val off = Options(false, false)

        fun decode(raw: String?): Options {
            if (raw == null) return Options()
            val p = raw.split('/')
            val legacy = p.size == 6 && p[0] == "1"
            val globalDark = p.size == 7 && p[0] == "2"
            val current = p.size == 7 && p[0] == "3"
            if (!legacy && !globalDark && !current) return off
            if (listOf(1, 2, 4).any { p[it] != "1" && p[it] != "0" }) return off
            if (globalDark && p[6] != "1" && p[6] != "0") return off
            val mode = Algorithm.entries.find { it.code == p[3] } ?: return off
            val exceptions = if (p[5].isBlank()) emptySet() else p[5].split(',').toSet()
            if (exceptions.any { !name.matches(it) }) return off
            val inverted =
                if (current && p[6].isNotBlank()) p[6].split(',').toSet() else emptySet()
            if (inverted.any { !name.matches(it) }) return off
            return Options(
                p[1] == "1",
                p[2] == "1",
                mode,
                Selection(p[4] == "1", exceptions),
                inverted,
            )
        }
    }
}
