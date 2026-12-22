package dev.alt0191.pxlaunchertweak.hook.icons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.os.Process
import dev.alt0191.pxlaunchertweak.BuildConfig

internal object UserApps {
    private fun isUserLauncherActivity(info: ActivityInfo): Boolean {
        val app = info.applicationInfo ?: return false
        // The package manager already resolves enabled activity aliases.
        return info.exported &&
            app.packageName != BuildConfig.APPLICATION_ID &&
            app.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
            android.os.UserHandle.getUserHandleForUid(app.uid) == Process.myUserHandle()
    }

    fun read(context: Context): Map<ComponentName, ActivityInfo> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return context.packageManager
            .queryIntentActivities(intent, 0)
            .asSequence()
            .mapNotNull { it.activityInfo }
            .filter(::isUserLauncherActivity)
            .associateBy { ComponentName(it.packageName, it.name) }
    }
}
