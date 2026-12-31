package hr.bozmund.symbiote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import android.net.Uri
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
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
    var showVoice by rememberSaveable { mutableStateOf(false) }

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
        showVoice -> VoiceScreen(
            base = piBase,
            token = piToken,
            onBack = { showVoice = false },
            modifier = modifier,
        )
        showSessions -> PiSessionListScreen(
            modifier = modifier,
            sessions = ui.sessions,
            currentKey = ui.currentKey,
            connUp = ui.conn is PiBridgeModel.Conn.Up,
            status = ui.status,
            onBack = { showSessions = false },
            onOpen = { file -> model.openSession(file); showSessions = false },
            onNew = { model.openSession("new"); showSessions = false },
            onTalk = { showVoice = true },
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun PiChatScreen(
    model: PiBridgeModel,
    ui: PiBridgeModel.UiState,
    onOpenSessions: () -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var input by remember { mutableStateOf("") }
    var expandedKeys by remember { mutableStateOf(setOf<String>()) }
    var pendingMic by remember { mutableStateOf(false) }
    var recordStartMs by remember { mutableStateOf(0L) }
    var showTerminal by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    var nearBottom by remember { mutableStateOf(true) }
    // Rows that already played their entrance; the history a chat opens with never animates.
    val entered = remember(ui.currentKey) { HashSet<String>() }
    val update by Updater.available.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var attachments by remember(ui.currentKey) { mutableStateOf(listOf<Attachment>()) }
    var viewing by remember { mutableStateOf<ChatImage?>(null) }

    fun addPictures(uris: List<Uri>) {
        val room = ImageAttach.MAX_ATTACHMENTS - attachments.size
        if (room <= 0 || uris.isEmpty()) return
        scrollScope.launch {
            for (uri in uris.take(room)) {
                runCatching { ImageAttach.prepare(context, uri) }
                    .onSuccess { a -> attachments = attachments + a }
                    .onFailure { model.note("Couldn't read that picture: ${it.message}") }
            }
        }
    }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(ImageAttach.MAX_ATTACHMENTS)) { uris ->
        addPictures(uris)
    }
    // The camera app writes into our cache through the FileProvider; the path
    // survives our process being stopped while the camera is open.
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val f = cameraPath?.let { File(it) }
        cameraPath = null
        if (f == null) return@rememberLauncherForActivityResult
        if (ok) addPictures(listOf(Uri.fromFile(f))) else f.delete()
    }
    fun takePhoto() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 3_600_000) it.delete() }
        val f = File(dir, "photo-${System.currentTimeMillis()}.jpg")
        cameraPath = f.path
        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", f))
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            (last?.index ?: 0) to listState.layoutInfo.totalItemsCount
        }.collectLatest { (lastIndex, total) ->
            nearBottom = total == 0 || lastIndex >= total - 3
        }
    }
    // Follow new content only when the reader is already near the bottom. This used to call
    // animateScrollToItem(last) on every streamed letter, which puts the START of the last row at
    // the top of the screen: a tall streaming reply made the whole chat jump back and forth.
    // Now the end of the list is followed in place, without animation.
    val tailSize = ui.messages.lastOrNull()?.let { it.text.length + it.thinking.length + it.toolOutput.length } ?: 0
    LaunchedEffect(ui.messages.size, tailSize, ui.streaming) {
        val count = listState.layoutInfo.totalItemsCount
        if (count == 0 || !nearBottom) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        // Far from the end (a chat that was just opened): jump close, then settle on the end.
        if (count - 1 - lastVisible > 2) listState.scrollToItem(count - 1)
        withFrameNanos { } // let the new content be measured first
        listState.scrollBy(1_000_000f) // clamped at the end of the list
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
    // Edge-to-edge windows are not resized for the keyboard: pad for it here,
    // or the keyboard covers the composer.
    Column(modifier.fillMaxSize().imePadding()) {
        TopAppBar(
            windowInsets = WindowInsets(0, 0, 0, 0),
            title = {
                Column {
                    Text(sessionTitle(ui), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                    ConnectionLine(ui)
                }
            },
            navigationIcon = {
                IconButton(onClick = onOpenSessions) { Icon(Icons.Outlined.Menu, contentDescription = "Open sessions") }
            },
            actions = {
                if (ui.terminalOwned) {
                    IconButton(onClick = { showTerminal = true }) { Icon(Icons.Outlined.Terminal, contentDescription = "Show the Konsole screen") }
                }
                IconButton(onClick = onNew) { Icon(Icons.Filled.Add, contentDescription = "New chat") }
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings") }
            },
        )
        AnimatedVisibility(visible = update != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth().clickable(onClick = onSettings)) {
                Text(
                    "Version ${update?.versionName ?: ""} is available · tap to install",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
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
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (ui.historyTruncated) {
                    item(key = "history-truncated") {
                        Text(
                            "Showing the latest part of a long chat (${ui.historyTotalEntries} events in total).",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                if (!ui.historyLoaded && ui.currentKey != null) {
                    item(key = "loading") {
                        WorkingIndicator("Loading chat…", Modifier.animateItem())
                    }
                } else if (ui.messages.isEmpty() && !ui.streaming) {
                    item(key = "empty") {
                        Text(
                            "No messages yet. Say something, or tap the mic to dictate.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp).animateItem(),
                        )
                    }
                }
                itemsIndexed(ui.messages, key = { _, m -> m.key }) { index, msg ->
                    val animate = index >= ui.historyCount && entered.add(msg.key)
                    EnterAnimation(animate, Modifier.animateItem()) {
                        MessageRow(
                            msg,
                            expanded = msg.key in expandedKeys,
                            loadImage = model::loadImage,
                            onOpenImage = { viewing = it },
                            // The question of the last reply is open until someone answers it.
                            choiceActive = index == ui.messages.lastIndex && !ui.streaming && ui.historyLoaded,
                            onChoose = { option -> model.send(UserChoice.answer(option), queue = false) },
                        ) {
                            expandedKeys = if (msg.key in expandedKeys) expandedKeys - msg.key else expandedKeys + msg.key
                        }
                    }
                }
                if (ui.streaming && ui.historyLoaded) {
                    item(key = "working") {
                        WorkingIndicator(workingLabel(ui), Modifier.animateItem())
                    }
                }
            }
            if (!nearBottom && ui.messages.isNotEmpty()) {
                FloatingActionButton(
                    onClick = {
                        scrollScope.launch {
                            val count = listState.layoutInfo.totalItemsCount
                            if (count > 0) listState.animateScrollToItem(count - 1)
                        }
                    },
                    // Keep it clear of Android's Back gesture area in immersive mode.
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).size(44.dp),
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Icon(Icons.Filled.ArrowDownward, contentDescription = "Scroll to newest message")
                }
            }
        }
        ComposerRow(
            ui = ui,
            input = input,
            attachments = attachments,
            onInput = { input = it },
            onSend = {
                model.send(input, queue = false, attachments) { ok ->
                    if (ok) {
                        input = ""
                        attachments = emptyList()
                    }
                }
            },
            onQueue = {
                model.send(input, queue = true, attachments) { ok ->
                    if (ok) {
                        input = ""
                        attachments = emptyList()
                    }
                }
            },
            onStop = { model.stop() },
            onMicTap = { micTap() },
            onPickPhotos = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
            onTakePhoto = { takePhoto() },
            onRemoveAttachment = { a -> attachments = attachments - a },
            recordStartMs = recordStartMs,
        )
    }

    if (showTerminal) {
        val terminalText by model.terminalText.collectAsStateWithLifecycle()
        TerminalSheet(terminalText) { showTerminal = false }
    }
    viewing?.let { img -> ImageViewer(img, model::loadImage) { viewing = null } }
}

/** "● Live · model · 2 devices" under the chat title. */
@Composable
private fun ConnectionLine(ui: PiBridgeModel.UiState) {
    val (dot, label) = when (ui.conn) {
        is PiBridgeModel.Conn.Up -> Color(0xFF48C78E) to if (ui.terminalOwned) "Konsole" else "Live"
        PiBridgeModel.Conn.Connecting -> MaterialTheme.colorScheme.tertiary to "Connecting…"
        else -> MaterialTheme.colorScheme.error to "Offline${ui.status.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
        val parts = buildList {
            add(label)
            ui.model?.let { add(it) }
            if (ui.clients > 1) add("${ui.clients} devices")
        }
        Text(
            parts.joinToString(" · "),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun workingLabel(ui: PiBridgeModel.UiState): String = when {
    ui.terminalOwned -> ui.activity.ifBlank { "Working…" }
    ui.activeTool != null -> "Running ${ui.activeTool}…"
    else -> "Working…"
}

/** New rows fade and rise into place; rows from the opening history appear as they are. */
@Composable
private fun EnterAnimation(animate: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) progress.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
    }
    Box(
        modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * 24.dp.toPx()
        },
    ) { content() }
}

/** Three pulsing dots and a shimmering label, like a chat app's "typing" state. */
@Composable
fun WorkingIndicator(label: String, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "working")
    val dotColor = MaterialTheme.colorScheme.primary
    Row(modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            val a by t.animateFloat(
                initialValue = 0.25f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    tween(520, easing = FastOutSlowInEasing),
                    RepeatMode.Reverse,
                    StartOffset(i * 170),
                ),
                label = "dot$i",
            )
            Box(
                Modifier.padding(end = 5.dp).size(7.dp)
                    .graphicsLayer {
                        alpha = a
                        scaleX = 0.7f + 0.3f * a
                        scaleY = 0.7f + 0.3f * a
                    }
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        val shift by t.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing)),
            label = "shimmer",
        )
        val base = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        val shine = MaterialTheme.colorScheme.onSurface
        val x = -300f + shift * 1200f
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium.copy(
                brush = Brush.linearGradient(listOf(base, shine, base), start = Offset(x, 0f), end = Offset(x + 300f, 0f)),
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp),
        )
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
    val divider = Regex("^[\\s─━═╌┄_-]{12,}$")
    val short = "─".repeat(24)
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

/** The Konsole screen, secondary to the chat: opened from the top bar. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TerminalSheet(text: String, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF111318),
    ) {
        val shown = remember(text) { if (text.isBlank()) "Waiting for Pi terminal output…" else tidyTerminalText(text) }
        val vertical = rememberScrollState()
        LaunchedEffect(vertical) {
            snapshotFlow { vertical.maxValue }.collect { vertical.scrollTo(it) } // stay at the newest lines
        }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp)) {
            Text("Konsole on Mony", style = MaterialTheme.typography.titleMedium, color = Color(0xFF9BCBFF))
            Text("The live screen of the terminal this chat runs in", style = MaterialTheme.typography.labelSmall, color = Color(0xFF9AA7B4))
            Box(Modifier.padding(top = 10.dp).heightIn(max = 560.dp).verticalScroll(vertical)) {
                Text(
                    shown,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFE1E5EC),
                    softWrap = false,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Composable
fun ComposerRow(
    ui: PiBridgeModel.UiState,
    input: String,
    attachments: List<Attachment>,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onQueue: () -> Unit,
    onStop: () -> Unit,
    onMicTap: () -> Unit,
    onPickPhotos: () -> Unit,
    onTakePhoto: () -> Unit,
    onRemoveAttachment: (Attachment) -> Unit,
    recordStartMs: Long,
) {
    // A Konsole chat takes every message as input for the terminal; queue,
    // steer and stop only exist for chats the bridge runs itself.
    val turnControls = ui.streaming && !ui.terminalOwned
    val hasContent = input.isNotBlank() || attachments.isNotEmpty()
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
      Column(Modifier.fillMaxWidth().animateContentSize()) {
        if (attachments.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (a in attachments) {
                    Box {
                        Image(
                            a.preview,
                            contentDescription = "Picture to send",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)),
                        )
                        Box(
                            Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).clip(CircleShape)
                                .background(Color(0xCC000000)).clickable { onRemoveAttachment(a) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove picture", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            if (ui.recording) {
                val secs by produceState(0f) {
                    while (true) {
                        value = (SystemClock.elapsedRealtime() - recordStartMs) / 1000f
                        delay(250)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onMicTap)
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(Color.Red))
                    Text("  ${secs.toLong()}s — tap to stop", style = MaterialTheme.typography.labelLarge)
                }
            } else {
                Box {
                    IconButton(onClick = { menu = true }, enabled = attachments.size < ImageAttach.MAX_ATTACHMENTS && !ui.uploading) {
                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = "Add a picture")
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("Photos") },
                            leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, contentDescription = null) },
                            onClick = {
                                menu = false
                                onPickPhotos()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Camera") },
                            leadingIcon = { Icon(Icons.Outlined.PhotoCamera, contentDescription = null) },
                            onClick = {
                                menu = false
                                onTakePhoto()
                            },
                        )
                    }
                }
                IconButton(onClick = onMicTap, enabled = !ui.transcribing) {
                    if (ui.transcribing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.Mic, contentDescription = "Record voice")
                    }
                }
                TextField(
                    value = input,
                    onValueChange = onInput,
                    placeholder = {
                        Text(
                            when {
                                ui.terminalOwned -> "Message symbiote in Konsole…"
                                ui.streaming -> "Add to this turn…"
                                else -> "Message…"
                            },
                        )
                    },
                    modifier = Modifier.weight(1f),
                    minLines = 1,
                    maxLines = 5,
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        disabledContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        disabledIndicatorColor = Color.Transparent,
                    ),
                )
            }
            if (turnControls && hasContent) {
                TextButton(onClick = onQueue, modifier = Modifier.padding(bottom = 4.dp)) { Text("Queue") }
            }
            if (turnControls && !hasContent) {
                FilledIconButton(
                    onClick = onStop,
                    modifier = Modifier.padding(4.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.onSurface),
                ) {
                    Icon(Icons.Filled.Stop, contentDescription = "Stop", tint = MaterialTheme.colorScheme.surface)
                }
            } else {
                FilledIconButton(
                    onClick = onSend,
                    enabled = hasContent && !ui.transcribing && !ui.uploading,
                    modifier = Modifier.padding(4.dp),
                ) {
                    if (ui.uploading) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Filled.ArrowUpward, contentDescription = if (turnControls) "Steer" else "Send")
                    }
                }
            }
        }
      }
    }
}

/** A picture in a chat bubble; tap to see it full screen. */
@Composable
private fun ChatImageThumb(
    img: ChatImage,
    loadImage: suspend (ChatImage, Int) -> ImageBitmap?,
    onOpen: (ChatImage) -> Unit,
) {
    var done by remember(img) { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(null, img) {
        value = loadImage(img, 480)
        done = true
    }
    Box(
        Modifier.size(width = 168.dp, height = 126.dp).clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant).clickable { onOpen(img) },
        contentAlignment = Alignment.Center,
    ) {
        val b = bitmap
        when {
            b != null -> Image(b, contentDescription = "Picture", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            done -> Icon(Icons.Outlined.BrokenImage, contentDescription = "Picture not available", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun ImageViewer(img: ChatImage, loadImage: suspend (ChatImage, Int) -> ImageBitmap?, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val bitmap by produceState<ImageBitmap?>(null, img) { value = loadImage(img, 2048) }
        Box(
            Modifier.fillMaxSize().background(Color.Black).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            val b = bitmap
            if (b != null) {
                Image(b, contentDescription = "Picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else {
                CircularProgressIndicator()
            }
        }
    }
}

@Composable
fun MessageRow(
    msg: ChatMsg,
    expanded: Boolean,
    loadImage: suspend (ChatImage, Int) -> ImageBitmap? = { _, _ -> null },
    onOpenImage: (ChatImage) -> Unit = {},
    choiceActive: Boolean = false,
    onChoose: (String) -> Unit = {},
    onToggle: () -> Unit,
) {
    when (msg.role) {
        "user" -> Column(
            Modifier.fillMaxWidth().padding(start = 48.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (msg.images.isNotEmpty()) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                ) {
                    for (img in msg.images) ChatImageThumb(img, loadImage, onOpenImage)
                }
            }
            if (msg.text.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    SelectionContainer {
                        Text(msg.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                    }
                }
            }
        }
        "assistant" -> Column(
            Modifier.fillMaxWidth().animateContentSize(spring(stiffness = Spring.StiffnessMediumLow)),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (msg.thinking.isNotBlank()) {
                // During generation reasoning is live content, not a hidden
                // debug panel. Completed reasoning stays collapsible.
                ThinkingSection(text = msg.thinking, expanded = expanded || msg.streaming, onToggle = onToggle)
            }
            val choice = remember(msg.text, msg.streaming) { if (msg.streaming) null else UserChoice.parse(msg.text) }
            val shown = if (msg.streaming) UserChoice.hideUnfinished(msg.text) else msg.text
            if (choice != null) {
                if (choice.before.isNotBlank()) SelectionContainer { MarkdownText(choice.before) }
                ChoiceCard(choice, choiceActive, onChoose)
                if (choice.after.isNotBlank()) SelectionContainer { MarkdownText(choice.after) }
            } else if (shown.isNotBlank() || msg.streaming) {
                SelectionContainer {
                    MarkdownText(shown + if (msg.streaming) " ▍" else "")
                }
            }
        }
        "tool" -> ToolCard(msg, expanded, onToggle)
        "note" -> Text(
            msg.text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        )
    }
}

/** The question of a [USER_CHOICE] block: tappable options while it is open, a plain list afterwards. */
@Composable
private fun ChoiceCard(choice: UserChoice, active: Boolean, onChoose: (String) -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(choice.question, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            choice.options.forEachIndexed { i, option ->
                if (active) {
                    OutlinedButton(onClick = { onChoose(option) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${i + 1}. $option", textAlign = TextAlign.Start, modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    Text(
                        "${i + 1}. $option",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
fun ToolCard(msg: ChatMsg, expanded: Boolean, onToggle: () -> Unit) {
    val hasOutput = msg.toolOutput.isNotBlank()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .clickable(enabled = hasOutput, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (msg.streaming) {
                    CircularProgressIndicator(Modifier.size(13.dp), strokeWidth = 1.5.dp)
                } else {
                    Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.secondary)
                }
                Text(msg.toolName ?: "tool", style = MaterialTheme.typography.labelLarge)
                Text(
                    msg.toolArgs.orEmpty(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (hasOutput) {
                    Icon(
                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = if (expanded) "Hide output" else "Show output",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (expanded && hasOutput) {
                Text(
                    tail(msg.toolOutput, 4000),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    softWrap = false,
                    modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
                )
            }
        }
    }
}

@Composable
fun ThinkingSection(text: String, expanded: Boolean, onToggle: () -> Unit) {
    Column(Modifier.fillMaxWidth().animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
        Row(
            Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Thinking", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Icon(
                if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                contentDescription = if (expanded) "Hide thinking" else "Show thinking",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (expanded) {
            Row(Modifier.height(IntrinsicSize.Min).padding(top = 4.dp)) {
                Box(Modifier.width(2.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                Text(
                    tail(text, 4000),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 10.dp),
                )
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
    onTalk: () -> Unit,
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
                    IconButton(onClick = onTalk) {
                        Icon(Icons.Filled.Mic, contentDescription = "Talk to MiniCPM")
                    }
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
                                Box(Modifier.size(9.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                                Text("  ", style = MaterialTheme.typography.bodySmall)
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    s.name?.takeIf { it.isNotBlank() } ?: chatLabel(s.file),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    "${relTime(s.mtime)} · ${sizeStr(s.size)}" +
                                        (if (s.live) " · live" else "") +
                                        (if (s.streaming) " · working" else ""),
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

/** The chat's name, else its first message, else when it started. Never a raw file name. */
private fun sessionTitle(ui: PiBridgeModel.UiState): String {
    ui.sessions.firstOrNull { it.file == ui.currentKey }?.name?.takeIf { it.isNotBlank() }?.let { return it }
    val prefix = if (ui.terminalOwned) "Konsole · " else ""
    val first = ui.messages.firstOrNull { it.role == "user" }?.text?.lineSequence()?.firstOrNull()?.trim()
    return when {
        !first.isNullOrBlank() -> prefix + first.take(60)
        ui.currentKey == null || ui.currentKey == "new" -> "New chat"
        else -> prefix + (startedLabel(ui.currentKey) ?: "Chat")
    }
}

private fun chatLabel(file: String): String = startedLabel(file)?.let { "Chat · $it" } ?: file.substringBeforeLast('_')

private val SESSION_START = Regex("^(\\d{4})-(\\d{2})-(\\d{2})T(\\d{2})-(\\d{2})")

/** "10.09. 17:46" from a Pi session file name (its UTC start time). */
private fun startedLabel(file: String): String? {
    val m = SESSION_START.find(file) ?: return null
    val (_, mon, day, h, min) = m.destructured
    return "$day.$mon. $h:$min UTC"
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
