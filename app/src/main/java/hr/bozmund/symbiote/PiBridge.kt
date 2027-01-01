package hr.bozmund.symbiote

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.Volatile
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** One session from the bridge's session list (`t:"sessions"`). */
data class PiSession(
    val file: String,
    val id: String?,
    val name: String?,
    val created: String?,
    val mtime: Long,
    val size: Long,
    val live: Boolean,
    val streaming: Boolean,
    val terminal: Boolean,
) {
    companion object {
        fun fromJson(o: JSONObject): PiSession = PiSession(
            file = o.optString("session"),
            id = o.optStringOrNull("id"),
            name = o.optStringOrNull("name"),
            created = o.optStringOrNull("created"),
            mtime = o.optLong("mtime"),
            size = o.optLong("size"),
            live = o.optBoolean("live"),
            streaming = o.optBoolean("streaming"),
            terminal = o.optBoolean("terminal"),
        )
    }
}

/** One row in the chat list (flattened from pi's message entries / events). */
@Immutable
data class ChatMsg(
    val key: String,
    val role: String, // "user" | "assistant" | "tool"
    val text: String,
    val thinking: String = "",
    val toolName: String? = null,
    val toolArgs: String? = null,
    val toolOutput: String = "",
    val streaming: Boolean = false,
    val images: List<ChatImage> = emptyList(),
)

/** A picture in a chat row: inline base64 (bridge chats) or a stored upload on mony (Konsole chats). */
@Immutable
data class ChatImage(
    val base64: String? = null,
    val uploadId: String? = null,
    val mimeType: String = "image/jpeg",
)

/** An extension dialog (select/confirm/input) waiting for an answer. */
data class DialogReq(
    val id: String,
    val method: String,
    val title: String,
    val message: String,
    val placeholder: String,
    val options: List<String>,
)

/** Tracks whether the app is in the foreground (set by MainActivity). */
object AppState {
    @Volatile var inForeground: Boolean = false
}

/**
 * Pi bridge client: one WebSocket to the mony bridge (v1 protocol), the
 * session list, the current chat (history + live events), extension dialogs,
 * and mic → WAV → /audio dictation. Mirrors ChatGPT semantics: the bridge
 * owns the pi processes; this client is a thin pointer + renderer.
 */
class PiBridgeModel(
    private val context: Context,
    private val piBase: String,
    private val piToken: String,
) {
    sealed interface Conn {
        object Down : Conn
        object Connecting : Conn
        object Up : Conn
    }

    data class UiState(
        val conn: Conn = Conn.Down,
        val sessions: List<PiSession> = emptyList(),
        val currentKey: String? = null,
        val currentSessionId: String? = null,
        val model: String? = null,
        val streaming: Boolean = false,
        val clients: Int = 0,
        val messages: List<ChatMsg> = emptyList(),
        val historyTruncated: Boolean = false,
        val historyTotalEntries: Int = 0,
        val activeTool: String? = null,
        val pendingDialog: DialogReq? = null,
        val dialogInfo: String? = null, // "answered on another device"
        val error: String? = null,
        val transcribing: Boolean = false,
        val recording: Boolean = false,
        val status: String = "",
        /** Ephemeral screen mirror for a Pi session owned by Konsole/tmux. */
        val terminalOwned: Boolean = false,
        /** The chat's history has arrived (until then, no "No messages yet"). */
        val historyLoaded: Boolean = false,
        /** Rows that came with the history; rows after these animate in. */
        val historyCount: Int = 0,
        /** One line about what Pi is doing, for the working indicator. */
        val activity: String = "",
        /** Pictures for a Konsole chat are being stored on mony. */
        val uploading: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    /** The Konsole screen mirror; only the "Show the Konsole screen" sheet reads it. */
    private val _terminalText = MutableStateFlow("")
    val terminalText: StateFlow<String> = _terminalText.asStateFlow()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        // Keeps a tailnet/mobile radio from silently dropping an idle socket.
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    @Volatile private var ws: WebSocket? = null
    private var connectJob: Job? = null
    private val backoffMs = AtomicLong(1000)
    private val connected = AtomicBoolean(false)
    /** Locally-echoed user prompts; dropped when the real event arrives. */
    private val pendingEchoes = java.util.Collections.synchronizedList(arrayListOf<String>())
    /** message_start and message_end of a user message must add one row, not two. */
    private val userDedup = UserMessageDedup { consumeEcho(it) }
    /** toolCallId → index in messages (to attach toolResult output). */
    private val toolIndex = HashMap<String, Int>()
    /** History + streamed entries → rows (guarded by itself: socket thread and UI thread). */
    private var builder = ChatBuilder()
    @Volatile private var recording: AudioRecord? = null
    private val recordChunks = ByteArrayOutputStream()
    private var recordJob: Job? = null

    init {
        ensureChannel()
    }

    // ------------------------------------------------------------------
    // Connection
    // ------------------------------------------------------------------

    fun connect() {
        if (connectJob?.isActive == true) return
        connectJob = scope.launch {
            var backoff = 1000L
            while (isActive) {
                _state.update { it.copy(conn = Conn.Connecting) }
                val up = openLink()
                if (up) {
                    backoff = 1000
                    // Stay until the link drops; the loop paces retries.
                    while (isActive && connected.get()) delay(500)
                }
                if (!isActive) break
                _state.update {
                    it.copy(
                        conn = Conn.Down,
                        streaming = false,
                        status = "reconnecting in ${backoff / 1000}s…",
                    )
                }
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(15_000)
            }
        }
    }

    fun disconnect() {
        connectJob?.cancel()
        connectJob = null
        connected.set(false)
        try {
            ws?.close(1000, "bye")
        } catch (_: Exception) {
        }
        ws = null
        _state.update { it.copy(conn = Conn.Down, streaming = false, status = "disconnected") }
    }

    /** Open the WS; block until it is up or the attempt fails. */
    private fun openLink(): Boolean = runCatching {
        val url = piBase.trimEnd('/') + "/ws?token=" + URLEncoder.encode(piToken, "UTF-8")
        val latch = CountDownLatch(1)
        var opened = false
        val socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(w: WebSocket, response: Response) {
                opened = true
                connected.set(true)
                _state.update { it.copy(conn = Conn.Up, status = "connected", error = null) }
                sendRaw("sessions")
                // Restore this device's pointer across reconnects.
                state.value.currentKey?.let { openSession(it) }
                latch.countDown()
            }

            override fun onMessage(w: WebSocket, text: String) {
                handleServerMessage(text)
            }

            override fun onClosing(w: WebSocket, code: Int, reason: String) {
                w.close(1000, null)
            }

            override fun onClosed(w: WebSocket, code: Int, reason: String) {
                linkLost("server closed")
            }

            override fun onFailure(w: WebSocket, t: Throwable, response: Response?) {
                val why = connectFailure(t, response?.code, piBase)
                if (!opened) _state.update { it.copy(error = why) }
                linkLost(why)
                latch.countDown()
            }
        })
        ws = socket
        if (!latch.await(20, TimeUnit.SECONDS)) {
            socket.cancel()
            _state.update { it.copy(error = "mony did not answer at $piBase. Is the VPN on?") }
        }
        opened
    }.getOrDefault(false)

    private fun linkLost(detail: String) {
        if (!connected.get()) return
        connected.set(false)
        _state.update { it.copy(conn = Conn.Down, streaming = false, status = "reconnecting… ($detail)") }
    }

    // ------------------------------------------------------------------
    // Server → client (v1 protocol)
    // ------------------------------------------------------------------

    private fun handleServerMessage(raw: String) {
        val msg = try {
            JSONObject(raw)
        } catch (_: Exception) {
            return
        }
        when (msg.optString("t")) {
            "hello" -> { /* handled in onOpen */ }
            "sessions" -> msg.optJSONArray("items")?.let { a ->
                val list = (0 until a.length()).map { PiSession.fromJson(a.getJSONObject(it)) }
                _state.update { it.copy(sessions = list) }
            }
            "state" -> {
                val key = msg.optStringOrNull("session")
                _state.update {
                    val terminal = msg.optString("source") == "terminal" || it.terminalOwned
                    it.copy(
                        currentKey = key ?: it.currentKey,
                        currentSessionId = msg.optStringOrNull("sessionId") ?: it.currentSessionId,
                        model = msg.optStringOrNull("model") ?: it.model,
                        // A Konsole chat's working state comes from its screen (terminal_snapshot).
                        streaming = if (terminal) it.streaming else msg.optBoolean("isStreaming", it.streaming),
                        clients = msg.optInt("clients", 0),
                        terminalOwned = terminal,
                    )
                }
                // A prompt that arrived before the session existed goes out now.
                val first = pendingFirstSend
                if (first != null && msg.optStringOrNull("sessionId") != null) {
                    pendingFirstSend = null
                    val cmd = JSONObject().put("type", if (first.queue) "follow_up" else "prompt").put("message", first.text)
                    first.images?.let { cmd.put("images", it) }
                    ws?.send(JSONObject().put("v", 1).put("op", "rpc").put("cmd", cmd).toString())
                }
            }
            "history" -> {
                val key = msg.optStringOrNull("session")
                val fresh = ChatBuilder().apply { addHistory(msg.optJSONArray("entries")) }
                val msgs = synchronized(this) {
                    builder = fresh
                    toolIndex.clear()
                    toolIndex.putAll(fresh.toolRows)
                    fresh.messages
                }
                _state.update {
                    it.copy(
                        currentKey = key ?: it.currentKey,
                        messages = msgs,
                        historyTruncated = msg.optBoolean("historyTruncated", false),
                        historyTotalEntries = msg.optInt("historyTotalEntries", msgs.size),
                        historyLoaded = true,
                        historyCount = msgs.size,
                    )
                }
                rememberLastKey(key)
            }
            // A finished entry Pi appended to a chat that Konsole owns.
            "entry" -> {
                val key = msg.optStringOrNull("session")
                val entry = msg.optJSONObject("entry") ?: return
                if (key != null && key != state.value.currentKey) return
                val msgs = synchronized(this) { if (builder.add(entry)) builder.messages else null } ?: return
                _state.update { it.copy(messages = msgs) }
            }
            "terminal_snapshot" -> {
                val key = msg.optStringOrNull("session")
                if (key == null || key == state.value.currentKey) _terminalText.value = msg.optString("text")
                _state.update {
                    if (key != null && key != it.currentKey) it
                    else it.copy(
                        terminalOwned = true,
                        // Older bridges send no "busy": assume working, as before.
                        streaming = msg.optBoolean("busy", true),
                        activity = msg.optString("activity"),
                        status = "Konsole live",
                    )
                }
            }
            "event" -> msg.optJSONObject("e")?.let { handleEvent(it) }
            "system" -> handleSystem(msg.optString("k"), msg)
            else -> {}
        }
    }

    private fun handleSystem(k: String, msg: JSONObject) {
        when (k) {
            "sessions_changed", "session_created", "session_reaped" -> sendRaw("sessions")
            "dialog_answered_by" -> {
                val by = msg.optString("by", "another device")
                val info = "Answered on $by"
                _state.update { it.copy(pendingDialog = null, dialogInfo = info) }
                scope.launch {
                    delay(4000)
                    _state.update { if (it.dialogInfo == info) it.copy(dialogInfo = null) else it }
                }
            }
            "error", "process_error", "watch_error", "inject_error", "terminal_lost" ->
                _state.update { it.copy(error = msg.optString("error")) }
            else -> {}
        }
    }

    private fun handleEvent(e: JSONObject) {
        when (e.optString("type")) {
            "agent_start" -> _state.update { it.copy(streaming = true, status = "Working") }

            "agent_settled" -> {
                synchronized(pendingEchoes) { pendingEchoes.clear() }
                _state.update { it.copy(streaming = false, status = "Ready", activeTool = null) }
                maybeNotifySettled()
            }

            "message_start" -> {
                val m = e.optJSONObject("message") ?: return
                when (m.optString("role")) {
                    "user" -> {
                        val text = contentText(m)
                        // Whoever sent it, the question is answered: close a dialog that is still open.
                        _state.update { it.copy(pendingDialog = null) }
                        if (userDedup.shouldAddAtStart(text)) {
                            _state.update { it.copy(messages = it.messages + ChatMsg(uuid(), "user", text, images = piContentImages(m))) }
                        }
                    }
                    "assistant" -> _state.update {
                        it.copy(messages = it.messages + ChatMsg(uuid(), "assistant", "", streaming = true))
                    }
                }
            }

            "message_update" -> {
                val aev = e.optJSONObject("assistantMessageEvent") ?: return
                when (aev.optString("type")) {
                    "text_delta" -> appendToLastAssistant(aev.optString("delta", ""), isThinking = false)
                    "thinking_delta" -> appendToLastAssistant(aev.optString("delta", ""), isThinking = true)
                    else -> {}
                }
            }

            "message_end" -> {
                val m = e.optJSONObject("message") ?: return
                when (m.optString("role")) {
                    "user" -> {
                        val text = contentText(m)
                        if (userDedup.shouldAddAtEnd(text)) {
                            _state.update { it.copy(messages = it.messages + ChatMsg(uuid(), "user", text, images = piContentImages(m))) }
                        }
                    }
                    "assistant" -> {
                        val text = contentText(m).ifEmpty { piErrorText(m) }
                        _state.update {
                            val msgs = it.messages.toMutableList()
                            val i = lastAssistantIndex(msgs)
                            if (i >= 0) {
                                val cur = msgs[i]
                                msgs[i] = cur.copy(text = text.ifEmpty { cur.text }, streaming = false)
                                it.copy(messages = msgs)
                            } else {
                                it.copy(messages = msgs + ChatMsg(uuid(), "assistant", text))
                            }
                        }
                    }
                    "toolResult" -> attachToolResult(m.optStringOrNull("toolCallId"), contentText(m))
                }
            }

            "tool_execution_start" -> {
                val toolCallId = e.optStringOrNull("toolCallId") ?: uuid()
                _state.update {
                    val msgs = it.messages.toMutableList()
                    msgs.add(
                        ChatMsg(
                            uuid(), "tool", "",
                            toolName = e.optString("toolName", "tool"),
                            toolArgs = argsSummary(e.optJSONObject("args")),
                            streaming = true,
                        ),
                    )
                    toolIndex[toolCallId] = msgs.lastIndex
                    it.copy(messages = msgs, activeTool = e.optString("toolName", "tool"), status = "Running ${e.optString("toolName", "tool")}")
                }
            }

            "tool_execution_update" -> {
                val toolCallId = e.optStringOrNull("toolCallId") ?: return
                val chunk = e.optJSONObject("result")?.optString("text") ?: e.optString("text", "")
                appendToolOutput(toolCallId, chunk)
            }

            "tool_execution_end" -> {
                val toolCallId = e.optStringOrNull("toolCallId") ?: return
                _state.update {
                    val i = toolIndex[toolCallId] ?: return@update it
                    if (i >= it.messages.size) return@update it
                    val msgs = it.messages.toMutableList()
                    msgs[i] = msgs[i].copy(streaming = false)
                    it.copy(messages = msgs, activeTool = null)
                }
            }

            "extension_ui_request" -> {
                val method = e.optString("method")
                if (method !in setOf("select", "confirm", "input")) return
                val options = e.optJSONArray("options")?.let { a ->
                    (0 until a.length()).map { a.getString(it) }
                } ?: emptyList()
                _state.update {
                    it.copy(
                        pendingDialog = DialogReq(
                            id = e.optString("id"),
                            method = method,
                            title = e.optString("title", ""),
                            message = e.optString("message", ""),
                            placeholder = e.optString("placeholder", ""),
                            options = options,
                        ),
                    )
                }
            }

            "response" -> {
                if (e.optString("command") == "get_state" && e.optBoolean("success")) {
                    val d = e.optJSONObject("data") ?: return
                    _state.update {
                        it.copy(
                            model = d.optJSONObject("model")?.optString("id") ?: it.model,
                            streaming = d.optBoolean("isStreaming", it.streaming),
                            currentSessionId = d.optStringOrNull("sessionId") ?: it.currentSessionId,
                        )
                    }
                }
            }
        }
    }

    private fun appendToLastAssistant(delta: String, isThinking: Boolean) {
        if (delta.isEmpty()) return
        _state.update {
            val i = lastAssistantIndex(it.messages)
            if (i < 0) return@update it
            val msgs = it.messages.toMutableList()
            val cur = msgs[i]
            msgs[i] = if (isThinking) cur.copy(thinking = (cur.thinking + delta).take(20_000))
            else cur.copy(text = cur.text + delta)
            it.copy(messages = msgs)
        }
    }

    private fun appendToolOutput(toolCallId: String, chunk: String) {
        if (chunk.isEmpty()) return
        _state.update {
            val i = toolIndex[toolCallId] ?: return@update it
            if (i >= it.messages.size) return@update it
            val msgs = it.messages.toMutableList()
            val cur = msgs[i]
            msgs[i] = cur.copy(toolOutput = tail(cur.toolOutput + chunk, 8000))
            it.copy(messages = msgs)
        }
    }

    private fun attachToolResult(toolCallId: String?, output: String) {
        _state.update {
            val i = toolCallId?.let { toolIndex[it] }
            if (i != null && i < it.messages.size) {
                val msgs = it.messages.toMutableList()
                msgs[i] = msgs[i].copy(toolOutput = output, streaming = false)
                it.copy(messages = msgs)
            } else it
        }
    }

    /** True if [text] matches a locally echoed prompt (then drops the echo). */
    private fun consumeEcho(text: String): Boolean =
        synchronized(pendingEchoes) {
            if (pendingEchoes.isNotEmpty() && pendingEchoes.first() == text) {
                pendingEchoes.removeAt(0)
                true
            } else false
        }

    // ------------------------------------------------------------------
    // Client → server
    // ------------------------------------------------------------------

    private fun sendRaw(op: String) {
        ws?.send(JSONObject().put("v", 1).put("op", op).toString())
    }

    /** Open (or create) a session. [key] is "new" or a session file name / id. */
    fun openSession(key: String) {
        pendingFirstSend = null
        _terminalText.value = ""
        synchronized(pendingEchoes) { pendingEchoes.clear() }
        synchronized(this) {
            builder = ChatBuilder()
            toolIndex.clear()
        }
        _state.update {
            it.copy(
                messages = emptyList(),
                historyTruncated = false,
                historyTotalEntries = 0,
                historyLoaded = key == "new",
                historyCount = 0,
                activity = "",
                activeTool = null,
                pendingDialog = null,
                dialogInfo = null,
                currentKey = if (key == "new") null else key,
                currentSessionId = null,
                terminalOwned = false,
                status = "opening…",
            )
        }
        ws?.send(JSONObject().put("v", 1).put("op", "open").put("session", key).toString())
        if (key != "new") rememberLastKey(key)
    }

    /**
     * Send a message. While streaming, a plain send becomes a steer (takes
     * over the current turn); [queue] forces a follow_up (runs after the turn).
     * If no session is open yet (fresh "new chat"), one is opened first and
     * the prompt goes out as soon as the bridge confirms the session.
     */
    private class PendingSend(val text: String, val queue: Boolean, val images: org.json.JSONArray?)

    @Volatile
    private var pendingFirstSend: PendingSend? = null

    /**
     * [onSent] reports whether the message went out; for a Konsole chat with
     * pictures that is after the upload, so the composer keeps text and
     * pictures when the upload fails.
     */
    fun send(text: String, queue: Boolean, attachments: List<Attachment> = emptyList(), onSent: (Boolean) -> Unit = {}) {
        val typed = text.trim()
        if (typed.isEmpty() && attachments.isEmpty()) return
        val t = typed.ifEmpty { ImageAttach.defaultMessage(attachments.size) }
        val st = state.value
        if (st.pendingDialog != null) _state.update { it.copy(pendingDialog = null) }
        if (st.terminalOwned) {
            if (attachments.isEmpty()) {
                sendToKonsole(t, emptyList())
                onSent(true)
                return
            }
            // Konsole takes only typed text: store the pictures on mony first,
            // then tell symbiote where they are.
            _state.update { it.copy(uploading = true, status = "Uploading ${attachments.size} picture(s)…") }
            scope.launch {
                val stored = try {
                    withContext(Dispatchers.IO) { attachments.map { uploadImage(it.jpeg) } }
                } catch (e: Exception) {
                    _state.update { it.copy(uploading = false, error = "Picture upload failed: ${friendlyError(e, "mony")}") }
                    onSent(false)
                    return@launch
                }
                _state.update { it.copy(uploading = false) }
                sendToKonsole(t, stored)
                onSent(true)
            }
            return
        }
        val images = if (attachments.isEmpty()) {
            null
        } else {
            org.json.JSONArray().apply {
                for (a in attachments) put(JSONObject().put("type", "image").put("data", a.base64).put("mimeType", "image/jpeg"))
            }
        }
        val shown = attachments.map { ChatImage(base64 = it.base64) }
        if (st.currentSessionId == null && !st.streaming) {
            openSession("new")
            _state.update { it.copy(messages = it.messages + ChatMsg(uuid(), "user", t, images = shown)) }
            synchronized(pendingEchoes) {
                pendingEchoes.addLast(t)
                while (pendingEchoes.size > 10) pendingEchoes.removeAt(0)
            }
            pendingFirstSend = PendingSend(t, queue, images)
            onSent(true)
            return
        }
        val type = when {
            st.streaming && queue -> "follow_up"
            st.streaming -> "steer"
            else -> "prompt"
        }
        _state.update { it.copy(messages = it.messages + ChatMsg(uuid(), "user", t, images = shown)) }
        synchronized(pendingEchoes) {
            pendingEchoes.addLast(t)
            while (pendingEchoes.size > 10) pendingEchoes.removeAt(0)
        }
        val cmd = JSONObject().put("type", type).put("message", t)
        if (images != null) cmd.put("images", images)
        ws?.send(JSONObject().put("v", 1).put("op", "rpc").put("cmd", cmd).toString())
        onSent(true)
    }

    /** A picture stored on mony: its file name (the id) and absolute path. */
    private class StoredImage(val id: String, val path: String)

    private fun uploadImage(jpeg: ByteArray): StoredImage {
        val req = Request.Builder()
            .url(piBase.trimEnd('/') + "/images")
            .header("Authorization", "Bearer $piToken")
            .post(jpeg.toRequestBody("image/jpeg".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val reason = runCatching { JSONObject(body).optString("error") }.getOrNull()?.ifBlank { null }
                throw java.io.IOException(reason ?: "HTTP ${resp.code}")
            }
            val o = JSONObject(body)
            return StoredImage(o.getString("id"), o.getString("path"))
        }
    }

    private fun sendToKonsole(text: String, stored: List<StoredImage>) {
        val full = buildString {
            append(text)
            for (s in stored) append('\n').append(ImageAttach.attachmentLine(s.path))
        }
        // Shown at once; Pi's own record of it replaces the echo when it lands.
        val msgs = synchronized(this) {
            builder.echo(text, stored.map { ChatImage(uploadId = it.id) })
            builder.messages
        }
        _state.update { it.copy(messages = msgs, status = "sent to Konsole") }
        ws?.send(JSONObject().put("v", 1).put("op", "terminal_input").put("text", full).put("send", true).toString())
    }

    private val imageCache = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(32)

    /** A chat picture for display (about [max] px), from the message itself or from mony. */
    suspend fun loadImage(img: ChatImage, max: Int): androidx.compose.ui.graphics.ImageBitmap? {
        val key = (img.uploadId ?: "b64:${img.base64?.length}:${img.base64?.hashCode()}") + "@$max"
        imageCache.get(key)?.let { return it }
        val bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = when {
                    img.base64 != null -> android.util.Base64.decode(img.base64, android.util.Base64.DEFAULT)
                    img.uploadId != null -> {
                        val req = Request.Builder()
                            .url(piBase.trimEnd('/') + "/images/" + img.uploadId)
                            .header("Authorization", "Bearer $piToken")
                            .build()
                        http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.bytes() else null }
                    }
                    else -> null
                }
                bytes?.let { ImageAttach.decode(it, max) }
            }.getOrNull()
        } ?: return null
        imageCache.put(key, bitmap)
        return bitmap
    }

    /** One-line status note (e.g. permission denied). */
    fun note(msg: String) {
        _state.update { it.copy(status = msg) }
    }

    fun stop() {
        if (state.value.terminalOwned) {
            note("Stop this Konsole session from Konsole")
            return
        }
        ws?.send(JSONObject().put("v", 1).put("op", "rpc").put("cmd", JSONObject().put("type", "abort")).toString())
        _state.update { it.copy(status = "stopping…") }
    }

    fun answerDialog(value: String?, confirmed: Boolean?, cancelled: Boolean?) {
        val d = state.value.pendingDialog ?: return
        val payload = JSONObject().put("v", 1).put("op", "dialog").put("id", d.id)
        if (cancelled == true) payload.put("cancelled", true)
        if (value != null) payload.put("value", value)
        if (confirmed != null) payload.put("confirmed", confirmed)
        ws?.send(payload.toString())
        _state.update { it.copy(pendingDialog = null) }
    }

    // ------------------------------------------------------------------
    // Dictation: mic → WAV → /audio → transcript
    // ------------------------------------------------------------------

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun startRecording(): Boolean {
        if (!hasMicPermission() || state.value.recording) return false
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(16000)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf,
            )
        } catch (_: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        recording = rec
        synchronized(recordChunks) { recordChunks.reset() }
        _state.update { it.copy(recording = true, status = "recording…") }
        try {
            rec.startRecording()
        } catch (e: Exception) {
            rec.release()
            recording = null
            _state.update { it.copy(recording = false, status = "mic error") }
            return false
        }
        val buf = ByteArray(minBuf)
        recordJob = scope.launch(Dispatchers.IO) {
            while (isActive && recording?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) synchronized(recordChunks) { recordChunks.write(buf, 0, n) }
                else if (n < 0) break
            }
        }
        return true
    }

    /** Stop recording, upload, hand the transcript to [onTranscript]. */
    fun stopRecording(onTranscript: (String) -> Unit) {
        val rec = recording ?: return
        recording = null
        try {
            rec.stop()
        } catch (_: Exception) {
        }
        rec.release()
        recordJob?.cancel()
        recordJob = null
        val pcm = synchronized(recordChunks) { recordChunks.toByteArray() }
        _state.update { it.copy(recording = false) }
        if (pcm.size < 3200) { // < ~0.1 s: ignore
            _state.update { it.copy(status = "too short — hold to talk") }
            return
        }
        val wav = toWav(pcm)
        _state.update { it.copy(transcribing = true, status = "transcribing…") }
        scope.launch(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(piBase.trimEnd('/') + "/audio")
                    .header("Authorization", "Bearer $piToken")
                    .post(wav.toRequestBody("audio/wav".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                    val transcript = JSONObject(text).optString("text").trim()
                    withContext(Dispatchers.Main) {
                        if (transcript.isBlank()) {
                            _state.update { it.copy(transcribing = false, status = "no words heard — try again") }
                        } else {
                            _state.update { it.copy(transcribing = false, status = "ready") }
                            onTranscript(transcript)
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _state.update {
                        it.copy(transcribing = false, error = "dictation failed: ${e.message}")
                    }
                }
            }
        }
    }

    /** 16 kHz mono S16LE WAV wrapper (the format whisper-cli expects). */
    private fun toWav(pcm: ByteArray): ByteArray {
        val rate = SAMPLE_RATE.toLong()
        val dataLen = pcm.size.toLong()
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun w16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        fun w32(v: Long) {
            out.write((v and 0xff).toInt())
            out.write(((v shr 8) and 0xff).toInt())
            out.write(((v shr 16) and 0xff).toInt())
            out.write(((v shr 24) and 0xff).toInt())
        }
        w("RIFF"); w32(36 + dataLen); w("WAVE"); w("fmt ")
        w32(16); w16(1); w16(1) // PCM, mono
        w32(rate); w32(rate * 2); w16(2); w16(16)
        w("data"); w32(dataLen)
        out.write(pcm)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun contentText(m: JSONObject): String = piContentText(m)

    private fun argsSummary(args: JSONObject?): String = piArgsSummary(args)

    private fun tail(s: String, n: Int): String =
        if (s.length <= n) s else s.substring(s.length - n)

    private fun lastAssistantIndex(msgs: List<ChatMsg>): Int {
        for (i in msgs.indices.reversed()) {
            if (msgs[i].role == "assistant" && msgs[i].streaming) return i
        }
        return -1
    }

    private fun rememberLastKey(key: String?) {
        if (key.isNullOrBlank() || key == "new") return
        context.getSharedPreferences("pi-ui", Context.MODE_PRIVATE)
            .edit().putString("last_session", key).apply()
    }

    fun lastSessionKey(): String? =
        context.getSharedPreferences("pi-ui", Context.MODE_PRIVATE).getString("last_session", null)

    private fun ensureChannel() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Pi sessions",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = "Notification when a pi session finishes working" },
        )
    }

    private fun maybeNotifySettled() {
        if (AppState.inForeground) return
        val s = state.value
        if (s.currentKey == null) return
        val lastText = s.messages.lastOrNull { it.role == "assistant" && it.text.isNotBlank() }?.text ?: ""
        val firstLine = lastText.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: "done"
        val name = s.sessions.firstOrNull { it.file == s.currentKey }?.name
            ?: (s.currentKey ?: "session").substringAfterLast('_').removeSuffix(".jsonl").take(8)
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                s.currentSessionId?.hashCode() ?: 1,
                android.app.Notification.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_send)
                    .setContentTitle("pi: $firstLine")
                    .setContentText(name)
                    .setAutoCancel(true)
                    .build(),
            )
        } catch (_: Exception) {
            // No POST_NOTIFICATIONS permission yet — fine.
        }
    }

    companion object {
        private const val CHANNEL_ID = "pi-sessions"
        private const val SAMPLE_RATE = 16000

        private fun uuid(): String = UUID.randomUUID().toString()
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).ifEmpty { null }
