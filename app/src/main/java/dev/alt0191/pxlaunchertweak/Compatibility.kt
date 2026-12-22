package dev.alt0191.pxlaunchertweak

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal data class Desktop(val pkg: String, val label: String, val version: Long)

internal object Compatibility {
    // The full hook set matches Android 17 Launcher3 internals; older major releases fail closed.
    fun supportsPlatform(sdk: Int = Build.VERSION.SDK_INT) = sdk == 37

    private fun home() = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)

    fun current(context: Context): Desktop? = runCatching {
        val pm = context.packageManager
        val activity =
            pm.resolveActivity(home(), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
                ?: return null
        val pkg = activity.packageName
        if (pkg == "android" || pkg == BuildConfig.APPLICATION_ID) return null
        Desktop(
            pkg,
            activity.applicationInfo.loadLabel(pm).toString(),
            pm.getPackageInfo(pkg, 0).longVersionCode,
        )
    }
        .getOrNull()

    fun matchesLauncher(context: Context): Boolean {
        val pkg = context.packageName
        if (!supportsPlatform() || pkg == BuildConfig.APPLICATION_ID) return false
        val activities =
            context.packageManager.queryIntentActivities(
                home().setPackage(pkg),
                PackageManager.MATCH_DEFAULT_ONLY,
            )
        if (activities.isEmpty()) return false
        if (Target.known(pkg)) return true
        // Custom scopes must actually host a Launcher3 home activity.
        val loader = context.classLoader
        val launcher = loader.loadClass("com.android.launcher3.Launcher")
        return activities.any { entry ->
            val info = entry.activityInfo ?: return@any false
            runCatching {
                    launcher.isAssignableFrom(loader.loadClass(info.targetActivity ?: info.name))
                }
                .getOrDefault(false)
        }
    }
}
