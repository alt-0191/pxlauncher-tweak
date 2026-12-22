package dev.alt0191.pxlaunchertweak.hook.animation

import android.graphics.Matrix
import android.graphics.Rect
import android.view.MotionEvent
import dev.alt0191.pxlaunchertweak.hook.field
import dev.alt0191.pxlaunchertweak.hook.method

internal const val LAUNCHER = "com.android.launcher3."
internal const val QS = "com.android.quickstep."

// Resolve symbols before installing hooks.
internal abstract class QuickstepSymbols(internal val loader: ClassLoader) {
    internal val callbacks = LauncherCallbacks(loader)
    internal val icon = loader.loadClass(LAUNCHER + "views.FloatingIconView")
    internal val open = callbacks.opening(icon, "mIconAlpha")
    internal val openUpdate = open.frameUpdate()
    internal val simulator = loader.loadClass(QS + "util.TaskViewSimulator")
    internal val spring = loader.loadClass(QS + "SwipeUpAnimationLogic\$SpringAnimationRunner")
    internal val springUpdate =
        spring.method("onUpdate", android.graphics.RectF::class.java, Float::class.java)
    internal val params = loader.loadClass(QS + "util.TransformParams")
    internal val target = loader.loadClass("android.view.RemoteAnimationTarget")
    internal val properties = loader.loadClass(QS + "util.SurfaceTransaction\$SurfaceProperties")
    internal val allSurfaces =
        open.declaredFields
            .single { f ->
                val element = f.type.componentType ?: return@single false
                !element.isPrimitive &&
                    runCatching {
                            element.field("mode").type == Int::class.java &&
                                element.field("taskId").type == Int::class.java &&
                                element.field("screenSpaceBounds").type == Rect::class.java &&
                                element.field("leash").type ==
                                    android.view.SurfaceControl::class.java
                        }
                        .getOrDefault(false)
            }
            .apply { isAccessible = true }
    private val surface = allSurfaces.type.componentType!!
    internal val mode = surface.field("mode")
    internal val launchId = surface.field("taskId")
    internal val launchBounds = surface.field("screenSpaceBounds")
    internal val launchLeash = surface.field("leash")
    internal val rotation = open.capture("rotationChange", Int::class.java)
    internal val launchIcon = open.capture("floatingView", icon)
    internal val launchMatrix = open.capture("matrix", Matrix::class.java)
    internal val launchCrop = open.capture("crop", Rect::class.java)
    internal val iconAlpha = open.field("mIconAlpha")
    internal val windowRadius = open.field("mWindowRadius")
    internal val value = iconAlpha.type.field("value")
    internal val radiusEnd = iconAlpha.type.field("endValue")
    internal val targetId = target.field("taskId")
    internal val targetBounds = target.field("screenSpaceBounds")
    internal val targetLeash = target.field("leash")
    internal val targetSet = params.field("mTargetSet")
    internal val targets = targetSet.type.field("apps")
    internal val targetAlpha = params.field("mTargetAlpha")
    internal val dragMatrix = simulator.field("mMatrix")
    internal val dragCrop = simulator.field("mTmpCropRect")
    internal val dragRadius = simulator.method("getCurrentCornerRadius")
    internal val homeMatrix = spring.field("mMatrix")
    internal val homeCrop = spring.field("mCropRect")
    internal val homeRadius = params.method("getCornerRadius")
    internal val setMatrix = properties.method("setMatrix", Matrix::class.java)
    internal val setCrop = properties.method("setWindowCrop", Rect::class.java)
    internal val setRadius = properties.method("setCornerRadius", Float::class.java)
    internal val setAlpha = properties.method("setAlpha", Float::class.java)
    internal val launcherClass = loader.loadClass(LAUNCHER + "Launcher")
    internal val visual by lazy { Backdrop.Api(loader, launcherClass, icon) }
    internal val swipe = loader.loadClass(QS + "AbsSwipeUpHandler")
    internal val controller = swipe.field("mRecentsAnimationController")
    internal val gesture = loader.loadClass(QS + "SwipeUpAnimationLogic").field("mGestureState")
    internal val reversal by lazy { ReversalSymbols(this) }
    internal val factory = spring.field("mAnimationFactory")
    internal val iconFactory = callbacks.homeFactory(icon, factory.type)
    internal val destination = iconFactory.method("getWindowTargetRect")
    internal var widget: WidgetSymbols? = null

    internal fun widgetFactory(value: Any?) = widget?.factory?.isInstance(value) == true

    internal fun widgetOpening(value: Any?) = widget?.open?.isInstance(value) == true
}

internal class ReversalSymbols(api: QuickstepSymbols) {
    private val swipe = api.swipe
    private val controller = api.controller
    val finishRequested = controller.type.field("mFinishRequested")
    val cancelled = swipe.field("mAnimationCanceled")
    val inputProxy = swipe.field("mInputConsumerProxy")
    val resume = swipe.method("resumeLastTask")
    val finishHome = controller.type.method("setWillFinishToHome", Boolean::class.java)
    val endTarget = api.loader.loadClass(QS + "GestureState\$GestureEndTarget")
    val lastTask = endTarget.field("LAST_TASK").get(null)
    val setEndTarget = api.gesture.type.method("setEndTarget", endTarget, Boolean::class.java)
    val inputMethod = inputProxy.type.method("onInputConsumerMotionEvent", MotionEvent::class.java)

    init {
        require(inputMethod.returnType == Boolean::class.java)
    }
}

internal class WidgetSymbols(symbols: QuickstepSymbols) {
    private val loader = symbols.loader
    private val floating = loader.loadClass(QS + "views.FloatingWidgetView")
    val open = symbols.callbacks.opening(floating, "mPreviewAlpha")
    val update = open.frameUpdate()
    val apps = open.capture("appSurfaces", symbols.allSurfaces.type)
    val view = open.capture("floatingView", floating)
    val matrix = open.capture("matrix", Matrix::class.java)
    val crop = open.capture("appWindowCrop", Rect::class.java)
    val alpha = open.field("mPreviewAlpha")
    val radius = open.field("mWindowRadius")
    val scale = open.field("mAppWindowScale")
    val translucent = open.capture("appTargetsAreTranslucent", Boolean::class.java)
    val original = floating.field("mAppWidgetView")
    val factory = symbols.callbacks.homeFactory(floating, symbols.factory.type)
    val destination = factory.method("getWindowTargetRect")

    init {
        require(
            alpha.type == symbols.iconAlpha.type &&
                radius.type == alpha.type &&
                scale.type == Float::class.java
        )
    }
}
