package no.byggtjeneste.symbiote

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class) // TopAppBar is experimental M3
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Counts consecutive starts where the previous run crashed (used for
        // the one-tap rollback offer in Settings).
        val crashCount = Updater.noteStart(this)
        setContent {
            MaterialTheme {
                Scaffold(topBar = {
                    TopAppBar(title = { Text("Symbiote work") })
                }) { inner ->
                    Root(Modifier.padding(inner), crashCount)
                }
            }
        }
    }
}

/** Top level: task list; tapping a task opens the detail screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Root(modifier: Modifier = Modifier, crashCount: Int = 0) {
    val context = LocalContext.current
    val settings = SettingsStore.getInstance(context)
    val base by settings.baseFlow.collectAsStateWithLifecycle()
    val token by settings.tokenFlow.collectAsStateWithLifecycle()
    val model = remember(base, token) { TaskModel(base, token) }
    val state by model.state.collectAsStateWithLifecycle()

    LaunchedEffect(base, token) {
        while (isActive) {
            model.refresh()
            delay(30_000)
        }
    }

    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }
    when {
        showSettings -> SettingsScreen(
            settings = settings,
            crashCount = crashCount,
            onBack = { showSettings = false },
        )
        state.selected != null -> TaskDetailScreen(
            task = state.selected!!,
            model = model,
            base = base,
            token = token,
            onBack = { model.select(null) },
        )
        else -> TaskListScreen(
            status = state.status,
            tasks = state.tasks,
            error = state.error,
            crashCount = crashCount,
            onTask = { model.select(it) },
            onSettings = { showSettings = true },
            onRefresh = { scope.launch { model.refresh() } },
        )
    }
}

@Composable
fun TaskListScreen(
    status: String,
    tasks: List<Task>,
    error: String?,
    crashCount: Int,
    onTask: (Task) -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        // Always reachable — on first run the user may need Settings before
        // the server is reachable at all.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(status.ifEmpty { "Connecting…" }, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onRefresh) { Text("Refresh") }
            OutlinedButton(onClick = onSettings) { Text("Settings") }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        if (crashCount > 0) {
            Text(
                "Warning: last session did not exit cleanly (${crashCount}x). Settings → Updates can roll back to the previous build.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (tasks.isEmpty() && error == null && status.isNotEmpty()) {
            Text("No tasks right now. The orchestrator starts work when you run: symbiote-ado run", style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tasks, key = { it.id }) { task ->
                TaskCard(task = task, onClick = { onTask(task) })
            }
        }
    }
}

@Composable
fun TaskCard(task: Task, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(task.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(task.state, style = MaterialTheme.typography.labelSmall)
            }
            Text("#${task.id}${task.repo?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun EmptyOrLoading(loading: Boolean, message: String = "") {
    if (loading) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator()
        }
    } else if (message.isNotEmpty()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message)
        }
    }
}
