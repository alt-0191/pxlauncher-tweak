package dev.alt0191.pxlaunchertweak

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Process
import android.util.Log
import dev.alt0191.pxlaunchertweak.hook.animation.AnimationStats
import dev.alt0191.pxlaunchertweak.prefs.Options

internal enum class HookGroup {
    WINDOW,
    WIDGET,
    REOPEN,
    CONTROLLER,
    RECENTS,
    BRIDGE,
    BACKDROP,
    PROFILE,
    TOUCH,
    FOLDER,
    ICONS,
}

internal enum class HookState {
    OFF,
    BLOCKED,
    READY,
    FAILED,
    FALLBACK,
}

internal data class HookReport(
    val state: HookState,
    val methods: List<String> = emptyList(),
    val error: String? = null,
    val rolledBack: Int = 0,
)

internal data class Diagnostics(
    val pid: Int,
    val groups: Map<HookGroup, HookReport>,
    val triggered: Set<String>,
    val animations: List<String> = emptyList(),
) {
    val registered = groups.values.sumOf { it.methods.size }
    val issues =
        groups.values.count { it.state == HookState.FAILED || it.state == HookState.FALLBACK }

    fun lines() = sequence {
        yieldAll(animations)
        for ((group, info) in groups) {
            yield(
                buildString {
                    append("[$group] ${info.state} registered=${info.methods.size}")
                    if (info.rolledBack > 0) append(" rolledBack=${info.rolledBack}")
                    info.error?.let { append(" · $it") }
                }
            )
            for (method in info.methods) {
                val state = if (method in triggered) "TRIGGERED" else "REGISTERED"
                yield("[$group] $state $method")
            }
        }
    }
}

internal class LauncherStatus(options: Options) {
    val animations = AnimationStats()
    private val triggered = mutableSetOf<String>()
    private val reports =
        HookGroup.entries
            .associateWith { group ->
                val enabled = if (group == HookGroup.ICONS) options.icons else options.animations
                HookReport(if (enabled) HookState.BLOCKED else HookState.OFF)
            }
            .toMutableMap()

    @Synchronized
    fun firstCall(signature: String) {
        triggered.add(signature)
        Log.d(Target.TAG, "TRIGGERED $signature")
    }

    fun logRegistration() {
        val data =
            synchronized(this) { Diagnostics(Process.myPid(), reports.toMap(), triggered.toSet()) }
        for (line in data.lines()) Log.i(Target.TAG, line)
    }

    @Synchronized
    fun record(group: HookGroup, report: HookReport) {
        reports[group] = report
    }

    @Synchronized
    fun failed(group: HookGroup, cause: Throwable, member: String? = null, rolledBack: Int = 0) {
        val problem = cause.cause ?: cause
        val detail =
            listOfNotNull(
                    member,
                    problem.javaClass.simpleName,
                    problem.message?.substringBefore(" on path:")?.take(240),
                )
                .joinToString(" · ")
        val old = reports.getValue(group)
        val state = if (old.methods.isEmpty()) HookState.FAILED else HookState.FALLBACK
        reports[group] = old.copy(state = state, error = detail, rolledBack = rolledBack)
    }

    @Synchronized
    fun snapshot(host: String) =
        Bundle().apply {
            putInt("protocol", PROTOCOL)
            putInt("pid", Process.myPid())
            putString("host", host)
            putStringArray("triggered", triggered.toTypedArray())
            putStringArray("animations", animations.snapshot().toTypedArray())
            for ((group, report) in reports) putBundle(
                group.name,
                Bundle().apply {
                    putString("state", report.state.name)
                    putStringArray("methods", report.methods.toTypedArray())
                    putString("error", report.error)
                    putInt("rolledBack", report.rolledBack)
                },
            )
        }

    fun register(context: Context) {
        context.registerReceiver(
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != QUERY || !isOrderedBroadcast) return
                    setResult(Activity.RESULT_OK, null, snapshot(context.packageName))
                }
            },
            IntentFilter(QUERY),
            BuildConfig.APPLICATION_ID + ".permission.READ_STATUS",
            null,
            Context.RECEIVER_EXPORTED,
        )
    }

    companion object {
        private const val PROTOCOL = 4
        private const val QUERY = BuildConfig.APPLICATION_ID + ".QUERY_STATUS"

        fun decode(data: Bundle, host: String): Diagnostics? {
            if (data.getInt("protocol") != PROTOCOL || data.getString("host") != host) return null
            return Diagnostics(
                data.getInt("pid"),
                HookGroup.entries.associateWith { group ->
                    val entry = data.getBundle(group.name) ?: return null
                    val state =
                        HookState.entries.find { it.name == entry.getString("state") }
                            ?: return null
                    HookReport(
                        state,
                        entry.getStringArray("methods")?.toList().orEmpty(),
                        entry.getString("error"),
                        entry.getInt("rolledBack"),
                    )
                },
                data.getStringArray("triggered")?.toSet() ?: return null,
                data.getStringArray("animations")?.toList().orEmpty(),
            )
        }

        fun query(context: Context, host: String, report: (Diagnostics?, Boolean) -> Unit) {
            val intent =
                Intent(QUERY)
                    .setPackage(host)
                    .addFlags(
                        Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND
                    )
            context.sendOrderedBroadcast(
                intent,
                null,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        val data = getResultExtras(false)
                        val received = resultCode == Activity.RESULT_OK && data != null
                        val result =
                            if (received) runCatching { decode(data, host) }.getOrNull() else null
                        report(result, received)
                    }
                },
                null,
                Activity.RESULT_CANCELED,
                null,
                null,
            )
        }
    }
}
