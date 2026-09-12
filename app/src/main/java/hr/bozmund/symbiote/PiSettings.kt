package hr.bozmund.symbiote

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiSettingsScreen(crashCount: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val settings = SettingsStore.getInstance(context)
    var base by remember { mutableStateOf(settings.piBaseFlow.value) }
    var token by remember { mutableStateOf(settings.piTokenFlow.value) }
    var result by remember { mutableStateOf("") }

    val auth = remember { GitHubAuth(GitHubAuth.okHttpTransport(Updater.http)) }
    val signedIn by settings.githubSignedInFlow.collectAsStateWithLifecycle()
    val login by settings.githubLoginFlow.collectAsStateWithLifecycle()
    var device by remember { mutableStateOf<GitHubAuth.DeviceCode?>(null) }
    var signInJob by remember { mutableStateOf<Job?>(null) }
    var ghMessage by remember { mutableStateOf("") }

    val installedName = remember { Updater.installedVersionName(context) }
    val installedCode = remember { Updater.installedVersionCode(context) }
    val available by Updater.available.collectAsStateWithLifecycle()
    var updateBusy by remember { mutableStateOf(false) }
    var updateMsg by remember { mutableStateOf("") }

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

    suspend fun checkForUpdates() {
        updateBusy = true
        updateMsg = "Checking GitHub…"
        try {
            val gh = auth.validAccessToken(settings)
            updateMsg = if (gh == null) {
                "Sign in with GitHub to check for updates."
            } else if (Updater.check(context, gh) == null) {
                "You're on the newest version ($installedName)."
            } else {
                ""
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            updateMsg = "Update check failed: ${friendlyError(e)}"
        } finally {
            updateBusy = false
        }
    }

    fun signIn() {
        signInJob = scope.launch {
            ghMessage = ""
            try {
                val code = auth.start()
                device = code
                clipboard.setText(AnnotatedString(code.userCode))
                val tokens = auth.awaitApproval(code)
                settings.saveGitHub(tokens)
                device = null
                settings.setGitHubLogin(runCatching { GitHubAuth.fetchLogin(Updater.http, tokens.access) }.getOrDefault(""))
                checkForUpdates()
            } catch (e: CancellationException) {
                device = null
                throw e
            } catch (e: Exception) {
                device = null
                ghMessage = friendlyError(e)
            }
        }
    }

    fun install(release: UpdateCheck.Release) {
        scope.launch {
            updateBusy = true
            try {
                val gh = auth.validAccessToken(settings) ?: throw IllegalStateException("Sign in with GitHub first.")
                updateMsg = "Downloading ${release.versionName}…"
                val apk = Updater.download(context, gh, release) { p -> updateMsg = "Downloading ${release.versionName}… $p%" }
                Updater.install(context, apk)
                updateMsg = "Opening the Android installer…"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateMsg = "Update failed: ${friendlyError(e)}"
            } finally {
                updateBusy = false
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Symbiote settings") },
            navigationIcon = { TextButton(onClick = onBack) { Text("Back") } },
        )
    }) { inner ->
        Column(
            Modifier.padding(inner).imePadding().padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // ---- Pi chat ----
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
            if (result.isNotBlank()) Text(result)

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ---- GitHub ----
            Text("GitHub", style = MaterialTheme.typography.titleMedium)
            val code = device
            when {
                !auth.configured -> Text(
                    "GitHub sign-in is not set up in this build yet.",
                    style = MaterialTheme.typography.bodySmall,
                )
                code != null -> Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Enter this code on GitHub", style = MaterialTheme.typography.labelLarge)
                        Text(
                            code.userCode,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 32.sp,
                            letterSpacing = 3.sp,
                        )
                        Text("It is copied to the clipboard.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(code.verificationUri)))
                            }) { Text("Open GitHub") }
                            TextButton(onClick = {
                                signInJob?.cancel()
                                device = null
                            }) { Text("Cancel") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("Waiting for you to approve it on GitHub…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                signedIn -> {
                    Text(if (login.isNotBlank()) "Signed in as $login" else "Signed in to GitHub")
                    OutlinedButton(onClick = {
                        settings.clearGitHub()
                        Updater.available.value = null
                        updateMsg = ""
                    }) { Text("Sign out") }
                }
                else -> {
                    Button(onClick = { signIn() }) { Text("Sign in with GitHub") }
                    Text(
                        "Used only to read this app's releases (read-only access to one repository).",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (ghMessage.isNotBlank()) Text(ghMessage, color = MaterialTheme.colorScheme.error)

            HorizontalDivider(Modifier.padding(vertical = 12.dp))

            // ---- Updates ----
            Text("Updates", style = MaterialTheme.typography.titleMedium)
            Text("Installed: $installedName ($installedCode)", style = MaterialTheme.typography.bodyMedium)
            val update = available
            if (update != null) {
                Text("Version ${update.versionName} (${update.versionCode}) is available.")
                Button(enabled = !updateBusy, onClick = { install(update) }) { Text("Install ${update.versionName}") }
            } else {
                Button(enabled = signedIn && !updateBusy, onClick = { scope.launch { checkForUpdates() } }) {
                    Text(if (updateBusy) "Checking…" else "Check for updates")
                }
            }
            Text(
                "Only builds newer than the installed one are offered. Android asks once to confirm the installation.",
                style = MaterialTheme.typography.bodySmall,
            )
            if (updateMsg.isNotBlank()) Text(updateMsg)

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
