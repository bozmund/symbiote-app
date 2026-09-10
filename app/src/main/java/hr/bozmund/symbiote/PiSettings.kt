package hr.bozmund.symbiote

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiSettingsScreen(crashCount: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = SettingsStore.getInstance(context)
    var base by remember { mutableStateOf(settings.piBaseFlow.value) }
    var token by remember { mutableStateOf(settings.piTokenFlow.value) }
    var result by remember { mutableStateOf("") }
    var updateBusy by remember { mutableStateOf(false) }
    val pairScanner = rememberLauncherForActivityResult(ScanContract()) { scan ->
        val value = scan.contents
        if (value.isNullOrBlank()) {
            result = "Pairing cancelled."
        } else {
            result = "Pairing…"
            CoroutineScope(Dispatchers.Main).launch {
                result = runCatching { Pairing.claim(context, value) }.fold(
                    onSuccess = {
                        base = settings.piBaseFlow.value
                        token = settings.piTokenFlow.value
                        "Paired securely. Return to chat to connect."
                    },
                    onFailure = { "Pairing failed: ${it.message ?: "invalid or expired QR"}" },
                )
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Symbiote settings") },
            navigationIcon = { OutlinedButton(onClick = onBack) { Text("Back") } },
        )
    }) { inner ->
        Column(
            Modifier.padding(inner).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()),
        ) {
            Text("Pi chat", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = base,
                onValueChange = { base = it },
                label = { Text("Mony Pi bridge URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "Use http://100.102.154.63:8096 while connected to Tailscale. Port 8095 is not chat.",
                style = MaterialTheme.typography.bodySmall,
            )
            Button(onClick = {
                pairScanner.launch(ScanOptions().apply {
                    setPrompt("Scan the QR shown by symbiote-pair-phone")
                    setBeepEnabled(false)
                    setOrientationLocked(false)
                })
            }) { Text("Pair phone by QR") }
            Text(
                "On Mony, run: sudo symbiote-pair-phone. The QR expires after five minutes and can only be used once.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Pi bridge token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = {
                settings.setPiBase(base)
                settings.setPiToken(token)
                result = "Saved. Return to chat to reconnect."
            }) { Text("Save") }
            Button(enabled = !updateBusy && token.isNotBlank(), onClick = {
                updateBusy = true
                result = "Downloading update…"
                CoroutineScope(Dispatchers.Main).launch {
                    result = runCatching {
                        val apk = Updater.downloadFromBridge(context, base, token) { p -> result = "Downloading update… $p%" }
                        Updater.install(context, apk)
                        "Opening Android installer…"
                    }.getOrElse { "Update failed: ${it.message ?: "unknown error"}" }
                    updateBusy = false
                }
            }) { Text(if (updateBusy) "Updating…" else "Update app from Mony") }
            Text(
                "Downloads the latest signed build directly from Mony. Android will ask once to confirm installation.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (result.isNotBlank()) Text(result, modifier = Modifier.padding(top = 12.dp))
            if (crashCount > 0) {
                Text(
                    "The previous app shutdown was not clean. This does not delete your Pi chats; they are stored on Mony and will reload after reconnecting.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

/** One pending notification target survives process death until PiTab consumes it. */
object PendingOpen {
    private const val PREFS = "pi-push"
    private const val SESSION = "session"

    fun store(context: android.content.Context, session: String) {
        context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
            .edit().putString(SESSION, session).apply()
    }

    fun consume(context: android.content.Context): String? {
        val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        val session = prefs.getString(SESSION, null)
        if (session != null) prefs.edit().remove(SESSION).apply()
        return session
    }
}
