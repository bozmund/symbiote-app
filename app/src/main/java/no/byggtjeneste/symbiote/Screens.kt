package no.byggtjeneste.symbiote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(settings: SettingsStore, onBack: () -> Unit) {
    var base by remember { mutableStateOf(settings.baseFlow.value) }
    var token by remember { mutableStateOf(settings.tokenFlow.value) }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Scaffold(topBar = { TopAppBar(title = { Text("Settings") }, navigationIcon = {
        OutlinedButton(onClick = onBack) { Text("Back") }
    }) }) { inner ->
        Column(
            Modifier
                .padding(inner)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            OutlinedTextField(
                value = base,
                onValueChange = { base = it },
                label = { Text("Server URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                "The phone must reach this address: home LAN, Tailscale (100.x), or the Pangolin HTTPS URL once it is up.",
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("API token") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    settings.setBase(base)
                    settings.setToken(token)
                    result = "Saved."
                }) { Text("Save") }
                OutlinedButton(onClick = {
                    scope.launch {
                        try {
                            val h = Api(base.trim(), token.trim()).health()
                            result = "Connected: shadow=${h.shadow}, ${h.tasks} task(s)."
                        } catch (e: Exception) {
                            result = "Connection failed: ${e.message}"
                        }
                    }
                }) { Text("Test") }
            }
            if (result.isNotEmpty()) {
                Text(result, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Actions available in each waiting state (the seven human taps). */
private val ACTIONS_BY_STATE = mapOf(
    "AWAITING_PLAN_APPROVAL" to listOf(
        "approve-plan" to "Approve plan",
        "reject-plan" to "Reject plan",
    ),
    "AWAITING_PUBLISH_APPROVAL" to listOf(
        "approve-publish" to "Approve publish",
        "reject-publish" to "Reject publish",
    ),
    "AWAITING_PIPELINE_APPROVAL" to listOf(
        "approve-pipeline" to "Queue build",
        "reject-pipeline" to "Skip build",
    ),
    "AWAITING_REVIEW_DECISION" to listOf(
        "request-fix" to "Fix comments",
        "publish-draft" to "Publish (review)",
    ),
    "AWAITING_MERGE_APPROVAL" to listOf(
        "approve-merge" to "Merge + dev build",
        "reject-merge" to "Hold",
    ),
    "TESTING" to listOf(
        "confirm-works" to "It works",
        "report-broken" to "Broken",
    ),
    "BLOCKED" to listOf("unblock" to "Unblock"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TaskDetailScreen(task: Task, model: TaskModel, base: String, token: String, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var showCreds by remember { mutableStateOf(false) }

    Scaffold(topBar = { TopAppBar(title = { Text("Task ${task.id}") }, navigationIcon = {
        OutlinedButton(onClick = onBack) { Text("Back") }
    }) }) { inner ->
        if (showCreds) {
            CredentialsScreen(base = base, token = token, onBack = { showCreds = false })
        } else {
            Column(
                Modifier
                    .padding(inner)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(task.title, style = MaterialTheme.typography.titleLarge)
                Text(
                    buildString {
                        append(task.state)
                        if (task.repo != null) append(" · ").append(task.repo)
                        task.adoState?.let { append(" · ADO: ").append(it) }
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
                message.takeIf { it.isNotEmpty() }?.let {
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }

                section("Plan") { task.plan?.let { Text(it) } }
                section("Commit message (what will be posted)") {
                    task.commitMessage?.let { Text(it) }
                    task.prTitle?.let { Text("PR title: $it") }
                    task.prBody?.let { Text("PR body:\n$it") }
                }
                section("Build") {
                    task.buildPhase?.let { Text("PR build: $it (${task.buildResult ?: "…"})") }
                    task.devBuildResult?.let { Text("Dev build: $it") }
                    task.prUrl?.let { Text("PR: $it") }
                    task.reviewSummary?.let { Text("Review: $it") }
                }
                section("Note") { task.note?.let { Text(it) } }
                section("Not done / skipped") {
                    task.notDone.forEach { Text("– $it") }
                }
                task.error?.let {
                    section("Error") { Text(it, color = MaterialTheme.colorScheme.error) }
                }

                val actions = ACTIONS_BY_STATE[task.state]
                if (!actions.isNullOrEmpty()) {
                    Text("Actions", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        actions.forEach { (name, label) ->
                            Button(
                                enabled = !busy,
                                colors = ButtonDefaults.buttonColors(),
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val new = model.doAction(task.id, name)
                                        busy = false
                                        message = if (new == null) "Action failed — see error above."
                                        else "Task is now: $new"
                                    }
                                },
                            ) { Text(label) }
                        }
                    }
                }
                if (task.error != null) {
                    OutlinedButton(onClick = { showCreds = true }) { Text("Send dev credentials") }
                }
                OutlinedButton(
                    enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        busy = true
                        scope.launch {
                            model.doAction(task.id, "discard")
                            busy = false
                            onBack()
                        }
                    },
                ) { Text("Discard task") }
            }
        }
    }
}

@Composable
fun CredentialsScreen(base: String, token: String, onBack: () -> Unit) {
    var env by remember { mutableStateOf("dev") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
        Text(
            "For the Playwright login wall. Stored server-side in /var/lib/ado-task-orchestrator/credentials.json (0600) and injected into the browser test.",
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            value = env,
            onValueChange = { env = it },
            label = { Text("Environment (dev/test)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = user,
            onValueChange = { user = it },
            label = { Text("Username") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = pass,
            onValueChange = { pass = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = user.isNotEmpty() && pass.isNotEmpty(),
                onClick = {
                    scope.launch {
                        try {
                            Api(base, token).sendCredentials(env, user, pass)
                            result = "Credentials sent. The task will retry on the next tick."
                        } catch (e: Exception) {
                            result = "Failed: ${e.message}"
                        }
                    }
                },
            ) { Text("Send") }
            OutlinedButton(onClick = onBack) { Text("Back") }
        }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        content()
    }
}
