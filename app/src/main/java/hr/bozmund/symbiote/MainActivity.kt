package hr.bozmund.symbiote

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        setContent { MaterialTheme { Root(Modifier.fillMaxSize(), crashCount) } }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_SESSION)?.let { PendingOpen.store(this, it) }
    }

    companion object {
        const val EXTRA_SESSION = "hr.bozmund.symbiote.session"
    }
}

/** Pi is the entire app. Work/ADO remains a separate server concern, never a mobile tab. */
@Composable
fun Root(modifier: Modifier = Modifier, crashCount: Int = 0) {
    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        PiSettingsScreen(crashCount = crashCount, onBack = { showSettings = false })
    } else {
        PiTab(modifier = modifier, onSettings = { showSettings = true })
    }
}
