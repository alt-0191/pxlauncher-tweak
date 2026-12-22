package dev.alt0191.pxlaunchertweak

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import dev.alt0191.pxlaunchertweak.Target.TAG
import dev.alt0191.pxlaunchertweak.hook.HookRuntime
import dev.alt0191.pxlaunchertweak.hook.animation.AnimationHooks
import dev.alt0191.pxlaunchertweak.hook.animation.installFolders
import dev.alt0191.pxlaunchertweak.hook.icons.ThemedIconHooks
import dev.alt0191.pxlaunchertweak.prefs.Options
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean

class ModuleMain : XposedModule() {
    private var process: String? = null
    private val installed = AtomicBoolean()
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    override fun onModuleLoaded(param: ModuleLoadedParam) {
        process =
            param.processName.takeIf { !param.isSystemServer && Compatibility.supportsPlatform() }
    }

    override fun onPackageReady(param: PackageReadyParam) {
        val pkg = param.packageName
        if (!param.isFirstPackage || process != pkg || pkg == BuildConfig.APPLICATION_ID) return
        if (
            !Target.known(pkg) &&
                runCatching {
                    param.classLoader.loadClass("com.android.launcher3.Launcher")
                }
                    .isFailure
        )
            return
        val attach = Application::class.java.getDeclaredMethod("attach", Context::class.java)
        hook(attach).intercept { chain ->
            val value = chain.proceed()
            val app = chain.thisObject as? Application
            if (app?.packageName == pkg && installed.compareAndSet(false, true)) {
                runCatching { configure(app) }
                    .onFailure { Log.e(TAG, "Initialization skipped", it) }
            }
            value
        }
    }

    private fun configure(app: Application) {
        if (!Compatibility.matchesLauncher(app)) return
        val host = app.packageName
        val state = Target.stateKey(host)
        val prefs = getRemotePreferences(Target.PREFS)
        val options = Options.decode(prefs.getString(state, null))
        val status = LauncherStatus(options)
        val runtime = HookRuntime(this, status)
        runCatching { status.register(app) }
            .onFailure { Log.w(TAG, "Launcher status unavailable", it) }
        if (options.animations) {
            runCatching {
                runtime.install(HookGroup.FOLDER) {
                    installFolders(app.classLoader, runtime, status)
                }
            }
                .onFailure { Log.w(TAG, "Folder hooks unavailable", it) }
            runCatching {
                val hooks = runCatching {
                    AnimationHooks(runtime, app.classLoader, status, host)
                }
                    .onFailure { status.failed(HookGroup.WINDOW, it) }
                    .getOrThrow()
                hooks.install()
            }
                .onFailure { Log.w(TAG, "Quickstep unavailable", it) }
        }
        if (options.icons)
            runCatching {
                runtime.install(HookGroup.ICONS) {
                    ThemedIconHooks(app, options, status).install(runtime)
                }
            }
                .onFailure { Log.e(TAG, "Icon hooks unavailable", it) }

        // Restart the launcher when the applied options change.
        val pending = AtomicBoolean()
        listener = SharedPreferences.OnSharedPreferenceChangeListener { current, key ->
            if (key != state) return@OnSharedPreferenceChangeListener
            val next =
                Options.decode(
                    current.getString(key, null) ?: return@OnSharedPreferenceChangeListener
                )
            if (next != options && pending.compareAndSet(false, true)) {
                Handler(Looper.getMainLooper())
                    .postDelayed(
                        {
                            if (
                                Application.getProcessName() == host &&
                                    Options.decode(current.getString(state, null)) != options
                            ) {
                                Log.i(TAG, "Restarting Launcher for applied options")
                                Process.killProcess(Process.myPid())
                            }
                            pending.set(false)
                        },
                        350L,
                    )
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        Log.i(TAG, "$host API $apiVersion animations=${options.animations} icons=${options.icons}")
        status.logRegistration()
    }
}
