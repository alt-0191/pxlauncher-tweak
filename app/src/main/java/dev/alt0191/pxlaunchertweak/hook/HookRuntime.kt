package dev.alt0191.pxlaunchertweak.hook

import dev.alt0191.pxlaunchertweak.HookGroup
import dev.alt0191.pxlaunchertweak.HookReport
import dev.alt0191.pxlaunchertweak.HookState
import dev.alt0191.pxlaunchertweak.LauncherStatus
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

internal fun Class<*>.field(name: String) = getDeclaredField(name).apply { isAccessible = true }

internal fun Class<*>.method(name: String, vararg types: Class<*>) =
    getDeclaredMethod(name, *types).apply { isAccessible = true }

// The chain is valid only during intercept().
internal class HookCall(private val chain: XposedInterface.Chain) {
    val thisObject: Any
        get() = checkNotNull(chain.thisObject)

    private var edited: Array<Any?>? = null

    operator fun get(index: Int): Any? =
        if (edited == null) chain.getArg(index) else edited!![index]

    operator fun set(index: Int, value: Any?) {
        val args = edited ?: chain.args.toTypedArray<Any?>().also { edited = it }
        args[index] = value
    }

    fun rollback() {
        edited = null
        consumed = false
        value = null
    }

    var consumed = false
        private set

    private var value: Any? = null
    var result: Any?
        get() = value
        set(next) {
            value = next
            consumed = true
        }

    private var failed = false

    fun hasThrowable() = failed

    fun runOriginal() {
        try {
            val args = edited
            value = if (args == null) chain.proceed() else chain.proceed(args)
        } catch (failure: Throwable) {
            failed = true
            throw failure
        }
    }
}

internal class HookRuntime(private val api: XposedInterface, private val status: LauncherStatus) {
    private var registering: String? = null
    private val registered = mutableListOf<String>()
    private var pending: MutableList<XposedInterface.HookHandle>? = null

    // An unavailable interface must not leave part of its hook group running.
    fun install(feature: HookGroup, group: () -> Unit) {
        check(pending == null)
        val handles = mutableListOf<XposedInterface.HookHandle>()
        pending = handles
        try {
            group()
            status.record(feature, HookReport(HookState.READY, registered.toList()))
        } catch (failure: Throwable) {
            var undone = 0
            for (handle in handles.asReversed()) {
                runCatching {
                    handle.unhook()
                    undone++
                }
                    .onFailure { failure.addSuppressed(it) }
            }
            status.failed(feature, failure, registering, undone)
            throw failure
        } finally {
            registering = null
            registered.clear()
            pending = null
        }
    }

    private fun Executable.signature(): String {
        val owner = declaringClass.name
        val member = if (this is Method) name else "<init>"
        return "$owner.$member" + parameterTypes.joinToString(", ", "(", ")") { it.simpleName }
    }

    fun hook(member: Executable, hooker: XposedInterface.Hooker) {
        val handles = checkNotNull(pending)
        val signature = member.signature()
        registering = signature
        val seen = AtomicBoolean()
        handles.add(
            api.hook(member).intercept { chain ->
                if (!seen.get() && seen.compareAndSet(false, true)) status.firstCall(signature)
                hooker.intercept(chain)
            }
        )
        registered.add(signature)
        registering = null
    }

    fun intercept(
        method: Executable,
        enabled: () -> Boolean,
        before: (HookCall) -> Unit,
        after: (HookCall) -> Unit,
    ) {
        hook(method) { chain ->
            if (!enabled()) return@hook chain.proceed()
            val call = HookCall(chain)
            before(call)
            try {
                if (!call.consumed) call.runOriginal()
            } finally {
                after(call)
            }
            call.result
        }
    }

    fun originalInvoker(method: Method) =
        api.getInvoker(method).setType(XposedInterface.Invoker.Type.ORIGIN)

    fun original(method: Method, receiver: Any, vararg args: Any?) =
        originalInvoker(method).invoke(receiver, *args)
}
