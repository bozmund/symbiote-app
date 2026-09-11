package hr.bozmund.symbiote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Pi tab: ChatGPT-style session list + live chat against the mony pi bridge.
 * [onSettings] opens the shared Settings screen (Pi URL + token live there).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiTab(modifier: Modifier = Modifier, onSettings: () -> Unit) {
    val context = LocalContext.current
    val settings = SettingsStore.getInstance(context)
    val piBase by settings.piBaseFlow.collectAsStateWithLifecycle()
    val piToken by settings.piTokenFlow.collectAsStateWithLifecycle()
    val model = remember(piBase, piToken) { PiBridgeModel(context, piBase, piToken) }
    val ui by model.state.collectAsStateWithLifecycle()
    var showSessions by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(model) {
        // A notification target wins over the last chat; otherwise restore the
        // last session pointer after an app/process restart. openSession stores
        // the key before the socket is ready and PiBridgeModel sends it onOpen.
        val target = PendingOpen.consume(context) ?: model.lastSessionKey()
        if (!target.isNullOrBlank()) model.openSession(target)
        model.connect()
        PushRegistration.refresh(context, piBase, piToken)
    }
    DisposableEffect(model) { onDispose { model.disconnect() } }

    // One-time notification permission (Android 13+) so "done" pushes work.
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    if (piToken.isBlank()) {
        Column(
            modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Pi not configured", style = MaterialTheme.typography.titleLarge)
            Text(
                "Set the Pi bridge URL and token in Settings.\n\n" +
                    "Tailnet (from the phone): http://100.102.154.63:8096\n" +
                    "From mony itself: http://127.0.0.1:8096\n" +
                    "Android emulator: http://10.0.2.2:8096",
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onSettings) { Text("Open Settings") }
        }
        return
    }

    when {
        showSessions -> PiSessionListScreen(
            modifier = modifier,
            sessions = ui.sessions,
            currentKey = ui.currentKey,
            connUp = ui.conn is PiBridgeModel.Conn.Up,
            status = ui.status,
            onBack = { showSessions = false },
            onOpen = { file -> model.openSession(file); showSessions = false },
            onNew = { model.openSession("new"); showSessions = false },
        )
        else -> PiChatScreen(model = model, ui = ui,
            onOpenSessions = { showSessions = true },
            onNew = { model.openSession("new") },
            onSettings = onSettings,
            modifier = modifier,
        )
    }

    ui.pendingDialog?.let { d ->
        DialogSheet(d) { value, confirmed, cancelled -> model.answerDialog(value, confirmed, cancelled) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiChatScreen(
    model: PiBridgeModel,
    ui: PiBridgeModel.UiState,
    onOpenSessions: () -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }
    var pendingMic by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    var nearBottom by remember { mutableStateOf(true) }

    LaunchedEffect(ui.messages.size) {
        val info = listState.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull()
        nearBottom = last == null || last.index >= info.totalItemsCount - 3
    }
    LaunchedEffect(listState) {
        snapshotFlow {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            (last?.index ?: 0) to listState.layoutInfo.totalItemsCount
        }.collectLatest { (lastIndex, total) ->
            nearBottom = total == 0 || lastIndex >= total - 3
        }
    }
    LaunchedEffect(ui.messages, ui.terminalText) {
        val count = listState.layoutInfo.totalItemsCount
        if (count > 0 && nearBottom) listState.animateScrollToItem(count - 1)
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && pendingMic) {
            pendingMic = false
            if (model.startRecording()) recordStartMs = SystemClock.elapsedRealtime()
        } else if (!granted) {
            model.note("microphone permission denied")
        }
    }

    fun micTap() {
        if (ui.recording) {
            model.stopRecording { transcript ->
                if (transcript.isNotBlank()) {
                    input = transcript // lands in the composer, editable before send
                }
            }
        } else if (ui.transcribing) {
            // still uploading
        } else if (!model.hasMicPermission()) {
            pendingMic = true
            micLauncher.launch(Manifest.permission.RECORD_AUDIO)
        } else if (model.startRecording()) {
            recordStartMs = SystemClock.elapsedRealtime()
        }
    }

    // [modifier] carries the outer tab bar's content padding — the chat must
    // fit inside it (no nested Scaffold: its bars fought the outer insets).
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            title = {
                Column {
                    Text(sessionTitle(ui), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ui.model?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                        if (ui.clients > 0) Text(
                            "${ui.clients} device${if (ui.clients == 1) "" else "s"}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        if (ui.streaming) {
                            CircularProgressIndicator(Modifier.size(10.dp), strokeWidth = 1.5.dp)
                            Text("working…", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = onOpenSessions) { Icon(Icons.Outlined.Menu, contentDescription = "Open sessions") }
            },
            actions = {
                IconButton(onClick = onNew) { Icon(Icons.Filled.Add, contentDescription = "New chat") }
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
            },
        )
        LiveStatusBar(ui)
        when (ui.conn) {
            PiBridgeModel.Conn.Down -> Text(
                "Disconnected — ${ui.status.ifBlank { "retrying" }}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            PiBridgeModel.Conn.Connecting -> Text(
                "Connecting…",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            else -> {}
        }
        ui.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp))
        }
        ui.dialogInfo?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(horizontal = 16.dp))
        }
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            if (ui.historyTruncated) {
                item(key = "history-truncated") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            "Showing the latest activity from a long session (${ui.historyTotalEntries} events total). Live updates appear below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
            if (ui.terminalOwned) {
                item(key = "konsole-live") { TerminalLivePanel(ui.terminalText) }
            }
            if (ui.messages.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "No messages yet. Say something, or tap the mic to dictate.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(ui.messages, key = { it.key }) { msg ->
                MessageRow(msg, expanded = msg.key in expandedKeys) {
                    expandedKeys = if (msg.key in expandedKeys) expandedKeys - msg.key else expandedKeys + msg.key
                }
            }
            }
            if (!nearBottom && ui.messages.isNotEmpty()) {
                FloatingActionButton(
                    onClick = { scrollScope.launch { listState.animateScrollToItem(ui.messages.lastIndex) } },
                    // Keep it clear of Android's Back gesture area in immersive mode.
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(Icons.Filled.ArrowDownward, contentDescription = "Scroll to newest message")
                }
            }
        }
        ComposerRow(
            ui = ui,
            input = input,
            onInput = { input = it },
            onSend = { model.send(input, queue = false); input = "" },
            onQueue = { model.send(input, queue = true); input = "" },
            onStop = { model.stop() },
            onMicTap = { micTap() },
            recordStartMs = recordStartMs,
        )
    }
}

@Composable
private fun LiveStatusBar(ui: PiBridgeModel.UiState) {
    val connected = ui.conn is PiBridgeModel.Conn.Up
    val active = ui.streaming || ui.activeTool != null
    val label = when {
        !connected -> "Offline"
        ui.terminalOwned -> "Konsole live"
        ui.activeTool != null -> "Working · ${ui.activeTool}"
        active -> "Working"
        else -> "Live · ready"
    }
    Surface(
        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape).background(
                    when {
                        !connected -> MaterialTheme.colorScheme.error
                        active -> MaterialTheme.colorScheme.primary
                        else -> Color(0xFF48C78E)
                    },
                ),
            )
            if (active) CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.5.dp)
            Text(label, style = MaterialTheme.typography.labelLarge)
            if (connected && !active) Text("Updates connected", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The bridge sends a plain-text snapshot of the desktop tmux pane, about 170
 * columns wide. Wrapped onto a phone, every full-width line became 4-5 lines and
 * Pi's box-drawing dividers became a dozen rows of dashes. Keep lines unwrapped
 * (long ones scroll sideways), drop trailing padding, shorten divider lines and
 * collapse runs of blank lines.
 */
internal fun tidyTerminalText(text: String): String {
    val divider = Regex("^[\\s\u2500\u2501\u2550\u254C\u2504_-]{12,}$")
    val short = "\u2500".repeat(24)
    val out = ArrayList<String>()
    for (raw in text.lines()) {
        val line = raw.trimEnd()
        val next = if (line.isNotEmpty() && divider.matches(line)) short else line
        if (next.isEmpty() && (out.isEmpty() || out.last().isEmpty())) continue
        if (next == short && out.lastOrNull() == short) continue
        out.add(next)
    }
    while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
    return out.joinToString("\n")
}

@Composable
private fun TerminalLivePanel(text: String) {
    val shown = remember(text) { if (text.isBlank()) "Waiting for Pi terminal output\u2026" else tidyTerminalText(text) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF111318),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text("Live from Mony \u00B7 Konsole", style = MaterialTheme.typography.labelLarge, color = Color(0xFF9BCBFF))
            Text(
                shown,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                color = Color(0xFFE1E5EC),
                softWrap = false,
                modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
fun ComposerRow(
    ui: PiBridgeModel.UiState,
    input: String,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onQueue: () -> Unit,
    onStop: () -> Unit,
    onMicTap: () -> Unit,
    recordStartMs: Long,
) {
    // While Pi is working the row used to hold mic + field + Queue + Steer + Stop.
    // On a phone the buttons left the text field about 30 dp, so its label wrapped
    // one letter per line. The turn controls now sit on their own row below it.
    Column(Modifier.fillMaxWidth().padding(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (ui.recording) {
                val secs by produceState(0f) {
                    while (true) {
                        value = (SystemClock.elapsedRealtime() - recordStartMs) / 1000f
                        delay(250)
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.pointerClick(onMicTap)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color.Red))
                        Text("  ${secs.toLong()}s \u2014 tap to stop", style = MaterialTheme.typography.labelLarge)
                    }
                }
            } else {
                IconButton(onClick = onMicTap, enabled = !ui.transcribing) {
                    if (ui.transcribing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Mic, contentDescription = "Record voice")
                    }
                }
            }
            OutlinedTextField(
                value = input,
                onValueChange = onInput,
                label = { Text(if (ui.streaming) "Add to this turn\u2026" else "Message\u2026 (tap mic to dictate)") },
                modifier = Modifier.weight(1f),
                minLines = 1,
                maxLines = 4,
            )
            if (!ui.streaming) {
                Button(onClick = onSend, enabled = input.isNotBlank() && !ui.transcribing) {
                    Icon(Icons.Filled.Send, contentDescription = null)
                    Text(" Send")
                }
            }
        }
        if (ui.streaming) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(onClick = onQueue, enabled = input.isNotBlank()) {
                    Text("Queue")
                }
                Button(onClick = onSend, enabled = input.isNotBlank()) {
                    Icon(Icons.Filled.Send, contentDescription = null)
                    Text(" Steer")
                }
                OutlinedButton(onClick = onStop) {
                    Icon(Icons.Filled.Stop, contentDescription = "Stop")
                }
            }
        }
    }
}

/** Makes a plain Box/Row tappable. */
private fun Modifier.pointerClick(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(onClick = onClick))

@Composable
fun MessageRow(msg: ChatMsg, expanded: Boolean, onToggle: () -> Unit) {
    when (msg.role) {
        "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Surface(
                shape = RoundedCornerShape(16.dp, 4.dp, 16.dp, 16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.widthIn(max = 340.dp),
            ) {
                Text(msg.text, modifier = Modifier.padding(10.dp))
            }
        }
        "assistant" -> Column(Modifier.fillMaxWidth()) {
            if (msg.thinking.isNotBlank()) {
                // During generation reasoning is live content, not a hidden
                // debug panel. Completed reasoning stays collapsible.
                ThinkingSection(text = msg.thinking, expanded = expanded || msg.streaming, onToggle = onToggle)
            }
            if (msg.text.isNotBlank() || msg.streaming) {
                Text(msg.text + if (msg.streaming) " ▍" else "", style = MaterialTheme.typography.bodyLarge)
            }
        }
        "tool" -> ToolCard(msg, expanded, onToggle)
    }
}

@Composable
fun ToolCard(msg: ChatMsg, expanded: Boolean, onToggle: () -> Unit) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)) {
        Column(Modifier.padding(8.dp).fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                Text(msg.toolName ?: "tool", style = MaterialTheme.typography.labelLarge)
                if (msg.streaming) CircularProgressIndicator(Modifier.size(10.dp), strokeWidth = 1.dp)
                Text(
                    if (msg.streaming) "running…" else "done",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            msg.toolArgs?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            if (msg.toolOutput.isNotBlank()) {
                TextButton(onClick = onToggle) {
                    Text(if (expanded) "hide output" else "view output")
                }
                if (expanded) Text(
                    tail(msg.toolOutput, 4000),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
fun ThinkingSection(text: String, expanded: Boolean, onToggle: () -> Unit) {
    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f)) {
        Column(Modifier.padding(8.dp).fillMaxWidth()) {
            TextButton(onClick = onToggle) {
                Text(if (expanded) "hide thinking" else "thinking… (tap to expand)", style = MaterialTheme.typography.labelMedium)
            }
            if (expanded) {
                Text(tail(text, 4000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PiSessionListScreen(
    sessions: List<PiSession>,
    currentKey: String?,
    connUp: Boolean,
    status: String,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("Sessions") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    Button(onClick = onNew) {
                        Icon(Icons.Filled.Add, contentDescription = null)
                        Text(" New chat")
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner)) {
            if (!connUp) {
                Text(
                    "Not connected — ${status.ifBlank { "connecting" }}",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(16.dp),
                )
            }
            if (sessions.isEmpty() && connUp) {
                Text("No sessions yet. Start a new chat.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            }
            LazyColumn {
                items(sessions, key = { it.file }) { s ->
                    Card(
                        onClick = { onOpen(s.file) },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (s.streaming) {
                                Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                                Text("  ", style = MaterialTheme.typography.bodySmall)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.name ?: s.file.substringBeforeLast('_'),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    "${relTime(s.mtime)} · ${sizeStr(s.size)}" +
                                        if (s.live) " · live" else "" +
                                        if (s.streaming) " · working" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DialogSheet(d: DialogReq, onAnswer: (value: String?, confirmed: Boolean?, cancelled: Boolean?) -> Unit) {
    var text by remember(d.id) { mutableStateOf("") }
    ModalBottomSheet(onDismissRequest = { onAnswer(null, null, true) }) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 40.dp)) {
            Text(d.title, style = MaterialTheme.typography.titleLarge)
            if (d.message.isNotBlank()) {
                Text(d.message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
            }
            when (d.method) {
                "select" -> d.options.forEach { opt ->
                    Button(onClick = { onAnswer(opt, null, null) }, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(opt)
                    }
                }
                "confirm" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onAnswer(null, true, null) }) { Text("Confirm") }
                    OutlinedButton(onClick = { onAnswer(null, null, true) }) { Text("Cancel") }
                }
                "input" -> {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(d.placeholder.ifBlank { "Answer" }) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                        Button(onClick = { onAnswer(text, null, null) }) { Text("Submit") }
                        OutlinedButton(onClick = { onAnswer(null, null, true) }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}

private fun sessionTitle(ui: PiBridgeModel.UiState): String {
    val name = ui.sessions.firstOrNull { it.file == ui.currentKey }?.name
    return name ?: (ui.currentKey?.substringBeforeLast('_') ?: "Pi")
}

private fun relTime(mtimeMs: Long): String {
    if (mtimeMs <= 0) return ""
    val mins = ((System.currentTimeMillis() - mtimeMs) / 60_000).coerceAtLeast(0)
    return when {
        mins < 1 -> "now"
        mins < 60 -> "${mins}m"
        mins < 60 * 24 -> "${mins / 60}h"
        else -> "${mins / (60 * 24)}d"
    }
}

private fun tail(s: String, n: Int): String =
    if (s.length <= n) s else s.substring(s.length - n)

private fun sizeStr(bytes: Long): String = when {
    bytes < 1024 -> "${bytes}B"
    bytes < 1024 * 1024 -> "${bytes / 1024}KB"
    else -> "%.1fMB".format(bytes / (1024.0 * 1024.0))
}
