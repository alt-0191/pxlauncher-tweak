package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.RectF
import android.view.View
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method

internal fun AnimationHooks.installBackdrop() {
    // A stale NORMAL reset can cancel the next launch.
    bind(
        visual.manager.type.method(
            "goToState",
            loader.loadClass(LAUNCHER + "statemanager.BaseState"),
            Boolean::class.java,
        ),
        before = { p ->
            if (
                cleaning.get() != true ||
                    p[0] !== visual.normal ||
                    openingResult.get() == null ||
                    !launchInProgress()
            )
                return@bind
            val home = launcher.get() ?: return@bind
            if (visual.manager.get(home) === p.thisObject && visual.onHome(p.thisObject)) {
                p.result = null
            }
        },
    )
    bind(
        visual.setDepth,
        before = { p ->
            val bg = backdrop ?: return@bind
            if (bg.controller === p.thisObject) p[0] = bg.depth(p[0] as Float)
        },
    )
    bind(
        visual.pause,
        before = { p ->
            val bg = backdrop ?: return@bind
            if (bg.controller === p.thisObject) p[0] = bg.pause(p[0] as Boolean)
        },
    )
    // Keep the spring target aligned with the scale drawn here.
    val follow =
        callbacks.find(QS + "util.ScalingWorkspaceRevealAnim", "workspace") { c ->
            c.field("\$workspace")
            c.field("\$siblingAnimation")
            c.field("\$originalTarget").type == RectF::class.java &&
                c.field("\$windowTargetRect").type == RectF::class.java &&
                c.method("onAnimationUpdate", android.animation.ValueAnimator::class.java)
                    .returnType == Void.TYPE
        }
    val view = follow.field("\$workspace")
    val original = follow.field("\$originalTarget")
    val targetRect = follow.field("\$windowTargetRect")
    val sibling = follow.field("\$siblingAnimation")
    val changed = sibling.type.method("onTargetPositionChanged")
    bind(
        follow.method("onAnimationUpdate", android.animation.ValueAnimator::class.java),
        before = { p ->
            val bg = backdrop ?: return@bind
            val w = view.get(p.thisObject) as? View ?: return@bind
            if (!bg.matches(w) || bg.stage != Phase.HOME) return@bind
            val rect = original.get(p.thisObject) as? RectF ?: return@bind
            val dest = targetRect.get(p.thisObject) as? RectF ?: return@bind
            val dx = (rect.centerX() - w.pivotX) * (bg.scale - 1f)
            val dy = (rect.centerY() - w.pivotY) * (bg.scale - 1f)
            if (dest.left != rect.left + dx || dest.top != rect.top + dy) {
                dest.set(rect.left + dx, rect.top + dy, rect.right + dx, rect.bottom + dy)
                sibling.get(p.thisObject)?.let { changed.invoke(it) }
            }
            p.result = null
        },
    )
}
