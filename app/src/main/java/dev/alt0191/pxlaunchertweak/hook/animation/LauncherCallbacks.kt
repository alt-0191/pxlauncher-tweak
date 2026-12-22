package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.RectF
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method
import java.lang.reflect.Field
import java.lang.reflect.Modifier

// Anonymous classes are not listed by getDeclaredClasses(). Require one matching layout.
internal class LauncherCallbacks(private val loader: ClassLoader) {
    private val classes = mutableMapOf<String, Set<Class<*>>>()

    private fun scan(owner: String, synthetic: Boolean): Set<Class<*>> {
        val candidates = linkedSetOf<Class<*>>()
        val range = if (synthetic) 0..15 else 1..32
        for (i in range) {
            try {
                candidates.add(loader.loadClass("$owner$i"))
            } catch (_: ClassNotFoundException) {} catch (_: LinkageError) {}
        }
        if (!synthetic)
            runCatching {
                candidates.addAll(loader.loadClass(owner.dropLast(1)).declaredClasses)
            }
        return candidates
    }

    fun find(
        owner: String,
        role: String,
        synthetic: Boolean = false,
        matches: (Class<*>) -> Boolean,
    ): Class<*> {
        val prefix = if (synthetic) "$owner\$\$ExternalSyntheticLambda" else "$owner\$"
        val candidates = classes.getOrPut(prefix) { scan(prefix, synthetic) }
        val found = candidates.filter { runCatching { matches(it) }.getOrDefault(false) }
        return found.singleOrNull() ?: error("$owner: ${found.size} matches for $role")
    }
}

internal fun Class<*>.capture(name: String, type: Class<*>): Field {
    val fields = declaredFields.filter { it.type == type && !Modifier.isStatic(it.modifiers) }
    val match =
        fields.singleOrNull { it.name == "val\$$name" || it.name == "\$$name" || it.name == name }
            ?: fields.singleOrNull()
            ?: throw NoSuchFieldException("${this.name}.$name")
    return match.apply { isAccessible = true }
}

internal fun Class<*>.frameUpdate() =
    try {
        method("onUpdate", Float::class.java, Boolean::class.java)
    } catch (_: NoSuchMethodException) {
        method("onUpdate", Float::class.java)
    }

internal fun LauncherCallbacks.opening(view: Class<*>, alpha: String) =
    find(LAUNCHER + "QuickstepTransitionManager", view.name) { c ->
        c.declaredFields.any { it.type == view } &&
            c.field(alpha).type == c.field("mWindowRadius").type &&
            c.frameUpdate().returnType == Void.TYPE
    }

internal fun LauncherCallbacks.homeFactory(view: Class<*>, base: Class<*>) =
    find(QS + "LauncherSwipeHandlerV2", view.name) { c ->
        base.isAssignableFrom(c) &&
            c.declaredFields.any { it.type == view } &&
            c.method("getWindowTargetRect").returnType == RectF::class.java
    }
