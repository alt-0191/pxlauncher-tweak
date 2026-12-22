package dev.alt0191.pxlaunchertweak

object Target {
    const val TAG = "PxLauncher"
    const val PIXEL = "com.google.android.apps.nexuslauncher"
    const val LAUNCHER3 = "com.android.launcher3"
    const val PREFS = "pxlauncher"
    private const val STATE = "applied_options"

    fun known(pkg: String) = pkg == PIXEL || pkg == LAUNCHER3

    fun stateKey(pkg: String) = if (pkg == PIXEL) STATE else "$STATE.$pkg"
}
