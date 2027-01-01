package hr.bozmund.symbiote

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
import org.json.JSONObject

/**
 * Push-to-talk voice chat with MiniCPM-o on mony (pi-bridge /voice/turn).
 * Hold the button, talk, let go: the recording goes to the bridge, MiniCPM
 * answers with text and speech, and the speech plays here. No tools yet.
 */
class VoiceModel(
    private val context: Context,
    private val base: String,
    private val token: String,
) {
    data class Turn(val heard: String, val reply: String, val ms: Long)

    data class UiState(
        val turns: List<Turn> = emptyList(),
        val recording: Boolean = false,
        val thinking: Boolean = false,
        val playing: Boolean = false,
        val engine: Boolean? = null,
        val status: String = "Hold the button and talk",
        val error: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(300, TimeUnit.SECONDS)
        .build()
    @Volatile private var recorder: AudioRecord? = null
    private val pcm = ByteArrayOutputStream()
    private var recordJob: Job? = null
    private var player: MediaPlayer? = null

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun request(path: String) = Request.Builder()
        .url(base.trimEnd('/') + path)
        .header("Authorization", "Bearer $token")

    fun checkEngine() {
        scope.launch(Dispatchers.IO) {
            val up = try {
                http.newCall(request("/voice/status").get().build()).execute().use { resp ->
                    resp.isSuccessful && JSONObject(resp.body?.string() ?: "{}").optBoolean("engine")
                }
            } catch (_: Exception) {
                false
            }
            _state.update {
                it.copy(engine = up, status = if (up) it.status else "The voice engine on mony is not running")
            }
        }
    }

    fun startRecording(): Boolean {
        val ui = state.value
        if (!hasMicPermission() || ui.recording || ui.thinking) return false
        stopPlayback()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(16000)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf)
        } catch (_: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        synchronized(pcm) { pcm.reset() }
        try {
            rec.startRecording()
        } catch (_: Exception) {
            rec.release()
            return false
        }
        recorder = rec
        _state.update { it.copy(recording = true, error = null, status = "Listening… let go when you're done") }
        val buf = ByteArray(minBuf)
        recordJob = scope.launch(Dispatchers.IO) {
            while (isActive && recorder?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) synchronized(pcm) { pcm.write(buf, 0, n) } else if (n < 0) break
            }
        }
        return true
    }

    fun stopAndSend() {
        val rec = recorder ?: return
        recorder = null
        try {
            rec.stop()
        } catch (_: Exception) {
        }
        rec.release()
        recordJob?.cancel()
        recordJob = null
        val audio = synchronized(pcm) { pcm.toByteArray() }
        if (audio.size < SAMPLE_RATE * 2 / 2) { // under half a second
            _state.update { it.copy(recording = false, status = "Too short — hold the button while you talk") }
            return
        }
        if (peakLevel(audio) < SILENCE_PEAK) {
            _state.update { it.copy(recording = false, status = "I heard only silence — check the microphone and try again") }
            return
        }
        _state.update { it.copy(recording = false, thinking = true, status = "MiniCPM is thinking…") }
        scope.launch(Dispatchers.IO) {
            try {
                val body = toWav(audio).toRequestBody("audio/wav".toMediaType())
                val json = http.newCall(request("/voice/turn").post(body).build()).execute().use { resp ->
                    val text = resp.body?.string() ?: ""
                    val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                    if (!resp.isSuccessful) throw Exception(obj.optString("error").ifBlank { "HTTP ${resp.code}" })
                    obj
                }
                val turn = Turn(json.optString("heard"), json.optString("text"), json.optLong("ms"))
                val speech = Base64.decode(json.optString("audio"), Base64.DEFAULT)
                withContext(Dispatchers.Main) {
                    _state.update {
                        it.copy(turns = it.turns + turn, thinking = false, engine = true, status = "Hold the button and talk")
                    }
                    if (speech.size > 44) play(speech)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(thinking = false, error = e.message ?: "voice turn failed", status = "Hold the button and talk") }
                }
            }
        }
    }

    fun newConversation() {
        if (state.value.thinking || state.value.recording) return
        stopPlayback()
        _state.update { it.copy(turns = emptyList(), error = null, thinking = true, status = "Starting a new conversation…") }
        scope.launch(Dispatchers.IO) {
            val error = try {
                http.newCall(request("/voice/reset").post(ByteArray(0).toRequestBody(null)).build()).execute().use { resp ->
                    if (resp.isSuccessful) null else "reset failed: HTTP ${resp.code}"
                }
            } catch (e: Exception) {
                e.message
            }
            _state.update { it.copy(thinking = false, error = error, status = "Hold the button and talk") }
        }
    }

    private fun play(wav: ByteArray) {
        stopPlayback()
        val file = File(context.cacheDir, "minicpm-reply.wav")
        file.writeBytes(wav)
        try {
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stopPlayback() }
                prepare()
                start()
            }
            _state.update { it.copy(playing = true) }
        } catch (e: Exception) {
            stopPlayback()
            _state.update { it.copy(error = "playback failed: ${e.message}") }
        }
    }

    fun stopPlayback() {
        player?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        player = null
        _state.update { it.copy(playing = false) }
    }

    fun release() {
        recorder?.let {
            try {
                it.stop()
            } catch (_: Exception) {
            }
            it.release()
        }
        recorder = null
        stopPlayback()
        scope.cancel()
    }

    private fun toWav(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun w16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        fun w32(v: Long) { for (i in 0 until 4) out.write(((v shr (8 * i)) and 0xff).toInt()) }
        val rate = SAMPLE_RATE.toLong()
        w("RIFF"); w32(36L + data.size); w("WAVE"); w("fmt ")
        w32(16); w16(1); w16(1); w32(rate); w32(rate * 2); w16(2); w16(16)
        w("data"); w32(data.size.toLong())
        out.write(data)
        return out.toByteArray()
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        /** 16-bit peak below which a recording is treated as silence (about -50 dBFS). */
        private const val SILENCE_PEAK = 100

        /** Loudest sample of 16-bit little-endian PCM. */
        internal fun peakLevel(pcm: ByteArray): Int {
            var peak = 0
            var i = 0
            while (i + 1 < pcm.size) {
                val v = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toInt()
                val a = if (v < 0) -v else v
                if (a > peak) peak = a
                i += 2
            }
            return peak
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceScreen(base: String, token: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val model = remember(base, token) { VoiceModel(context, base, token) }
    val ui by model.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    LaunchedEffect(model) {
        model.checkEngine()
        if (!model.hasMicPermission()) micLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(ui.turns.size) {
        if (ui.turns.isNotEmpty()) listState.animateScrollToItem(ui.turns.size - 1)
    }
    DisposableEffect(model) { onDispose { model.release() } }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                windowInsets = WindowInsets(0, 0, 0, 0),
                title = { Text("Talk to MiniCPM") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { model.newConversation() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "New conversation")
                    }
                },
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (ui.turns.isEmpty()) {
                    item {
                        Text(
                            "Hold the button, talk in English, and let go. MiniCPM answers out loud. " +
                                "It remembers the conversation until you tap ↻.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(ui.turns) { t ->
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        if (t.heard.isNotBlank()) {
                            Text("You: ${t.heard}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Card(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                            Text(t.reply.ifBlank { "(no words, only sound)" }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(12.dp))
                        }
                        Text("${t.ms / 100 / 10.0} s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            ui.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp))
            }
            Text(
                if (ui.playing) "Speaking… (hold to interrupt)" else ui.status,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(8.dp),
            )
            Box(Modifier.fillMaxWidth().padding(bottom = 24.dp), contentAlignment = Alignment.Center) {
                val color = when {
                    ui.recording -> MaterialTheme.colorScheme.error
                    ui.thinking -> MaterialTheme.colorScheme.surfaceVariant
                    else -> MaterialTheme.colorScheme.primary
                }
                Box(
                    Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(color)
                        .pointerInput(model) {
                            detectTapGestures(onPress = {
                                if (!model.hasMicPermission()) {
                                    micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                } else if (model.startRecording()) {
                                    tryAwaitRelease()
                                    model.stopAndSend()
                                }
                            })
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Mic, contentDescription = "Hold to talk", tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(44.dp))
                }
            }
        }
    }
}
