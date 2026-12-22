package dev.alt0191.pxlaunchertweak.prefs

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.alt0191.pxlaunchertweak.Compatibility
import dev.alt0191.pxlaunchertweak.Desktop
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.Target
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.Executors

internal object SettingsStore : XposedServiceHelper.OnServiceListener {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private var service: XposedService? = null
    private var registered = false
    var desktop by mutableStateOf<Desktop?>(null)
        private set

    var launcherScoped by mutableStateOf(false)
        private set

    var framework by mutableStateOf("")
        private set

    var applied by mutableStateOf(Options())
        private set

    var draft by mutableStateOf(Options())
    var saving by mutableStateOf(false)
        private set

    var message by mutableStateOf<Int?>(null)

    fun connect(context: Context) {
        val home = Compatibility.current(context)
        if (desktop?.pkg != home?.pkg) {
            launcherScoped = false
            saving = false
            applied = Options()
            draft = applied
            message = null
        }
        desktop = home
        if (!registered) {
            registered = true
            runCatching { XposedServiceHelper.registerListener(this) }
                .onFailure {
                    registered = false
                    message = R.string.failed_connect
                }
        } else service?.let { refresh(it) }
    }

    override fun onServiceBind(service: XposedService) {
        main.post {
            this.service = service
            refresh(service)
        }
    }

    override fun onServiceDied(service: XposedService) {
        main.post {
            if (this.service === service) {
                this.service = null
                launcherScoped = false
                framework = ""
                saving = false
            }
        }
    }

    private fun refresh(bound: XposedService) {
        val home = desktop ?: return
        io.execute {
            val snapshot = runCatching {
                val scoped = home.pkg in bound.scope
                val options =
                    Options.decode(
                        bound
                            .getRemotePreferences(Target.PREFS)
                            .getString(Target.stateKey(home.pkg), null)
                    )
                Triple(scoped, "${bound.frameworkName} · API ${bound.apiVersion}", options)
            }
                .getOrNull()
            main.post {
                if (service !== bound || desktop?.pkg != home.pkg || saving) return@post
                launcherScoped = snapshot?.first == true
                framework = snapshot?.second.orEmpty()
                if (snapshot != null) {
                    if (applied == draft) draft = snapshot.third
                    applied = snapshot.third
                }
            }
        }
    }

    @SuppressLint("UseKtx") // KTX edit() discards commit()'s Boolean result.
    fun applyChanges() {
        val bound = service ?: return
        val home = desktop ?: return
        if (!Compatibility.supportsPlatform() || !launcherScoped || saving || draft == applied)
            return
        val next = draft
        saving = true
        io.execute {
            val ok = runCatching {
                home.pkg in bound.scope &&
                    bound
                        .getRemotePreferences(Target.PREFS)
                        .edit()
                        .putString(Target.stateKey(home.pkg), next.encode())
                        .commit()
            }
                .getOrDefault(false)
            main.post {
                if (service !== bound || desktop?.pkg != home.pkg) return@post
                saving = false
                if (ok) applied = next
                message = if (ok) R.string.saved else R.string.failed_save
            }
        }
    }
}
