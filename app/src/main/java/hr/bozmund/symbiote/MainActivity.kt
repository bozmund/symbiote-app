package hr.bozmund.symbiote

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()
        val crashCount = Updater.noteStart(this)
        val app = applicationContext as Application
        var started = 0
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                started++
                AppState.inForeground = true
            }

            override fun onActivityStopped(activity: android.app.Activity) {
                started = (started - 1).coerceAtLeast(0)
                AppState.inForeground = started > 0
            }

            override fun onActivityCreated(activity: android.app.Activity, state: Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, state: Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
        intent?.getStringExtra(EXTRA_SESSION)?.let { PendingOpen.store(this, it) }
        // The Surface gives every screen the theme background and light text;
        // without it, text with no explicit colour came out black on dark.
        setContent {
            MaterialTheme(colorScheme = SymbioteDark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root(Modifier.fillMaxSize(), crashCount) }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_SESSION)?.let { PendingOpen.store(this, it) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    companion object {
        const val EXTRA_SESSION = "hr.bozmund.symbiote.session"
    }
}

private val SymbioteDark = darkColorScheme(
    primary = Color(0xFF9CCAFF),
    onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF123D63),
    onPrimaryContainer = Color(0xFFD4E8FF),
    secondary = Color(0xFFA9D0B8),
    secondaryContainer = Color(0xFF203B2B),
    background = Color(0xFF101419),
    onBackground = Color(0xFFE1E7ED),
    surface = Color(0xFF101419),
    onSurface = Color(0xFFE1E7ED),
    surfaceVariant = Color(0xFF1E2730),
    onSurfaceVariant = Color(0xFFC2CDD7),
    error = Color(0xFFFFB4AB),
)

/** Pi is the entire app. Work/ADO remains a separate server concern, never a mobile tab. */
@Composable
fun Root(modifier: Modifier = Modifier, crashCount: Int = 0) {
    val context = LocalContext.current
    var showSettings by remember { mutableStateOf(false) }
    // A quiet update check at start: when a newer build exists, the chat
    // shows an "update available" banner.
    LaunchedEffect(Unit) {
        runCatching { Updater.check(context) }
    }
    if (showSettings) {
        PiSettingsScreen(crashCount = crashCount, onBack = { showSettings = false })
    } else {
        PiTab(modifier = modifier, onSettings = { showSettings = true })
    }
}
