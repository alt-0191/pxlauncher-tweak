package dev.alt0191.pxlaunchertweak.ui

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope.SlideDirection
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.alt0191.pxlaunchertweak.Compatibility
import dev.alt0191.pxlaunchertweak.Diagnostics
import dev.alt0191.pxlaunchertweak.LauncherStatus
import dev.alt0191.pxlaunchertweak.R
import dev.alt0191.pxlaunchertweak.Target
import dev.alt0191.pxlaunchertweak.prefs.Options
import dev.alt0191.pxlaunchertweak.prefs.SettingsStore
import dev.alt0191.pxlaunchertweak.ui.theme.PxLauncherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Page {
    HOME,
    APPS,
    PREVIEW,
    DIAGNOSTICS,
    ABOUT,
}

class MainActivity : ComponentActivity() {
    private var generation by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        generation++
        SettingsStore.connect(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("appearance", Context.MODE_PRIVATE)
        setContent {
            var theme by remember {
                mutableStateOf(
                    AppTheme.entries.find { it.name == prefs.getString("theme", null) }
                        ?: AppTheme.SYSTEM
                )
            }
            val dark =
                when (theme) {
                    AppTheme.SYSTEM -> isSystemInDarkTheme()
                    AppTheme.LIGHT -> false
                    AppTheme.DARK -> true
                }
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(0, 0) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            PxLauncherTheme(dark) {
                TweakApp(
                    generation,
                    theme,
                    { choice ->
                        theme = choice
                        prefs.edit { putString("theme", choice.name) }
                    },
                    {
                        SettingsStore.connect(this)
                        generation++
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TweakApp(
    generation: Int,
    theme: AppTheme,
    onTheme: (AppTheme) -> Unit,
    refresh: () -> Unit,
) {
    val context = LocalContext.current
    val store = SettingsStore
    val draft = store.draft
    val locales = LocalConfiguration.current.locales
    val apps by
        produceState<List<AppEntry>?>(null, generation, draft.icons, locales) {
            if (!draft.icons) {
                value = null
                return@produceState
            }
            value =
                withContext(Dispatchers.IO) {
                    runCatching { PreviewIcons.entries(context) }.getOrDefault(emptyList())
                }
        }
    val desktop = store.desktop
    val supported = Compatibility.supportsPlatform() && desktop != null
    val host = desktop?.pkg
    val ready = supported && store.launcherScoped
    var data by remember(host, ready, store.applied) { mutableStateOf<Diagnostics?>(null) }
    var notice by remember(host, ready, store.applied) { mutableIntStateOf(R.string.reading) }
    LaunchedEffect(host, ready, store.applied, generation) {
        if (host == null || !ready) return@LaunchedEffect
        var waiting = true
        var replied = false
        notice = R.string.reading
        try {
            kotlinx.coroutines.delay(500)
            repeat(2) {
                runCatching {
                    LauncherStatus.query(context.applicationContext, host) { result, received ->
                        if (waiting) {
                            replied = true
                            data = result
                            notice = if (received) R.string.old_report else R.string.no_report
                        }
                    }
                }
                    .onFailure {
                        data = null
                        notice = R.string.no_report
                    }
                kotlinx.coroutines.delay(1800)
            }
            if (!replied) {
                data = null
                notice = R.string.no_report
            }
        } finally {
            waiting = false
        }
    }
    val report = data
    val summary =
        when {
            !Compatibility.supportsPlatform() -> stringResource(R.string.needs_android)
            desktop == null -> stringResource(R.string.no_desktop)
            !ready ->
                stringResource(
                    if (store.framework.isEmpty()) R.string.waiting_framework
                    else R.string.not_scoped
                )
            report == null -> stringResource(notice)
            report.issues > 0 ->
                stringResource(R.string.diag_issues, report.registered, report.issues)
            else -> stringResource(R.string.diag_summary, report.registered)
        }
    val confirmed = host != null && (Target.known(host) || report != null)
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    val back = { page = Page.HOME }
    val homeScroll = rememberScrollState()
    val snackbar = remember { SnackbarHostState() }
    BackHandler(page != Page.HOME, onBack = back)
    val message = store.message?.let { stringResource(it) }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            store.message = null
        }
    }
    val surface = MaterialTheme.colorScheme.surfaceContainerLow
    Scaffold(containerColor = surface, snackbarHost = { SnackbarHost(snackbar) }) { inset ->
        Box(
            Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset),
            contentAlignment = androidx.compose.ui.Alignment.TopCenter,
        ) {
            AnimatedContent(
                page,
                label = "settings page",
                modifier = Modifier.widthIn(max = 620.dp).fillMaxSize().clipToBounds(),
                transitionSpec = {
                    val forward = targetState != Page.HOME
                    val direction = if (forward) SlideDirection.Start else SlideDirection.End
                    val motion = tween<IntOffset>(310, easing = FastOutSlowInEasing)
                    val enter =
                        slideIntoContainer(direction, motion) { if (forward) it else it / 4 }
                    val exit =
                        slideOutOfContainer(direction, motion) { if (forward) it / 4 else it }
                    (enter togetherWith exit)
                        .apply {
                            targetContentZIndex = if (forward) 1f else 0f
                        }
                        .using(null)
                },
            ) { screen ->
                Box(Modifier.fillMaxSize().background(surface)) {
                    when (screen) {
                        Page.APPS -> ApplicationPicker(apps, draft, { store.draft = it }, back)
                        Page.PREVIEW -> IconPreviewPage(apps, draft, back)
                        Page.DIAGNOSTICS -> DiagnosticsPage(desktop, report, summary, refresh, back)
                        Page.ABOUT ->
                            AboutPage(back) {
                                store.draft = Options()
                                back()
                            }
                        Page.HOME ->
                            Column {
                                Box(Modifier.weight(1f)) {
                                    HomePage(
                                        apps,
                                        draft,
                                        supported,
                                        summary,
                                        report,
                                        homeScroll,
                                        theme,
                                        onTheme,
                                        { page = Page.DIAGNOSTICS },
                                        { store.draft = it },
                                        { page = Page.APPS },
                                        { page = Page.PREVIEW },
                                        { page = Page.ABOUT },
                                    )
                                }
                                ApplyBar(supported, confirmed)
                            }
                    }
                }
            }
        }
    }
}
