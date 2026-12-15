package com.paper.reader

import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import com.paper.reader.core.ui.CrashReportDialog
import com.paper.reader.core.diagnostics.CrashReporter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.paper.reader.core.ui.LocalFoldState
import com.paper.reader.core.ui.PaperColors
import com.paper.reader.core.ui.PaperTheme
import com.paper.reader.core.ui.rememberFoldState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as PaperApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setContent {
            // Start from the stored choice's system default so the first frame isn't the wrong theme.
            val themeId by appContainer.preferencesStore.appThemeFlow.collectAsState(initial = null)
            PaperTheme(themeId = themeId) {
                SystemBarAppearance()
                CompositionLocalProvider(LocalFoldState provides rememberFoldState(this)) {
                    PaperAppShell(container = appContainer)
                    // The error from the last crash, if there was one, ready to copy.
                    var crashReport by remember { mutableStateOf(CrashReporter.pending(this@MainActivity)) }
                    crashReport?.let { report ->
                        val close = {
                            CrashReporter.dismiss(this@MainActivity)
                            crashReport = null
                        }
                        CrashReportDialog(report = report, onCopy = close, onDismiss = close)
                    }
                }
            }
        }
        // Pre-warm the Chromium WebView provider off the UI critical path so opening an EPUB
        // doesn't stall on cold library load.
        lifecycleScope.launch(Dispatchers.IO) {
            delay(400L)
            runCatching { WebSettings.getDefaultUserAgent(applicationContext) }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            appContainer.catalogRepository.recheckReachabilityOnForeground()
        }
        // All-files access may have just been granted in system Settings: move books into the
        // Paper folder (a no-op when everything is already there).
        appContainer.libraryFolderMover.launchOrganize()
    }

    /** Bar colors and icon contrast follow the active theme; transparent bars support immersive reader. */
    @Composable
    private fun SystemBarAppearance() {
        val page = PaperColors.ReadingPage
        val dark = PaperColors.isDark
        SideEffect {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.Transparent.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.Transparent.toArgb()
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(page.toArgb()))
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
}
