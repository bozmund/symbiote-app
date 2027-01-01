package hr.bozmund.symbiote

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Turns Pi session entries into chat rows. The same code handles the history
 * a chat opens with and each `entry` the bridge streams from a chat that
 * Konsole owns, so both look alike. Row keys come from entry ids: a history
 * that is sent again keeps its keys (nothing re-animates) and an entry that
 * arrives twice is ignored.
 */
class ChatBuilder {
    private val rows = ArrayList<ChatMsg>()
    private val tools = HashMap<String, Int>() // toolCallId -> row index
    private val seen = HashSet<String>() // entry ids already added
    private val echoes = ArrayList<String>() // keys of user rows shown before Pi recorded them

    val messages: List<ChatMsg> get() = rows.toList()
    val toolRows: Map<String, Int> get() = HashMap(tools)

    /** A whole history, in timestamp order (pi lists entries from the leaf back to the root). */
    fun addHistory(entries: JSONArray?) {
        if (entries == null) return
        val ordered = (0 until entries.length())
            .mapNotNull { i -> entries.optJSONObject(i)?.let { i to it } }
            .sortedWith(compareBy<Pair<Int, JSONObject>> { it.second.optString("timestamp", "") }.thenBy { it.first })
        for ((_, e) in ordered) add(e)
        // A tool call without a result is still running only at the very end.
        val lastOther = rows.indexOfLast { it.role != "tool" }
        for (i in rows.indices) {
            if (rows[i].role == "tool" && rows[i].streaming && i < lastOther) rows[i] = rows[i].copy(streaming = false)
        }
    }

    /** Adds one entry. Returns false when nothing changed (a repeat, or a type the chat does not show). */
    fun add(e: JSONObject): Boolean {
        val id = e.optString("id").ifEmpty { null }
        if (id != null && id in seen) return false
        val base = id ?: UUID.randomUUID().toString()
        val changed = when (e.optString("type")) {
            "message" -> addMessage(base, e.optJSONObject("message"))
            "compaction" -> {
                rows += ChatMsg("$base:c", "note", "Earlier messages were summarized to save context")
                true
            }
            else -> false
        }
        if (id != null) seen += id
        return changed
    }

    /** Shows [text] at once as the user's message; the matching entry from Pi later takes its place. */
    fun echo(text: String, images: List<ChatImage> = emptyList()): ChatMsg {
        val row = ChatMsg("echo:" + UUID.randomUUID(), "user", text, images = images)
        rows += row
        echoes += row.key
        return row
    }

    private fun addMessage(base: String, m: JSONObject?): Boolean {
        if (m == null) return false
        when (m.optString("role")) {
            "user" -> {
                // Konsole messages carry pictures as attachment lines; bridge
                // chats carry them as image blocks.
                val (text, uploads) = ImageAttach.splitAttachments(piContentText(m))
                val images = piContentImages(m) + uploads.map { ChatImage(uploadId = it) }
                if (text.isBlank() && images.isEmpty()) return false
                val echo = echoes.indexOfFirst { key ->
                    rows.firstOrNull { it.key == key }?.let { r -> r.text == text && r.images.size == images.size } == true
                }
                if (echo >= 0) {
                    echoes.removeAt(echo) // already on screen
                    return false
                }
                rows += ChatMsg("$base:u", "user", text, images = images)
                return true
            }
            "assistant" -> {
                val before = rows.size
                var pendingText = ""
                var thinking = ""
                var n = 0
                fun flushText() {
                    if (pendingText.isNotBlank()) rows += ChatMsg("$base:${n++}", "assistant", pendingText.trim(), thinking = thinking)
                    pendingText = ""
                    thinking = ""
                }
                val content = m.optJSONArray("content")
                if (content != null) {
                    for (j in 0 until content.length()) {
                        val b = content.optJSONObject(j) ?: continue
                        when (b.optString("type")) {
                            "text" -> pendingText += b.optString("text")
                            "thinking" -> thinking += b.optString("thinking")
                            "toolCall" -> {
                                flushText()
                                val callId = b.optString("id").ifEmpty { UUID.randomUUID().toString() }
                                rows += ChatMsg(
                                    "$base:${n++}", "tool", "",
                                    toolName = b.optString("name", "tool"),
                                    toolArgs = piArgsSummary(b.optJSONObject("arguments")),
                                    streaming = true,
                                )
                                tools[callId] = rows.lastIndex
                            }
                        }
                    }
                }
                // A failed model call has no content: show why instead of nothing,
                // once (Pi retries the same failure several times).
                if (rows.size == before && pendingText.isBlank()) {
                    val err = piErrorText(m)
                    if (err.isNotEmpty() && rows.lastOrNull()?.text != err) pendingText = err
                }
                flushText()
                return rows.size > before
            }
            "toolResult" -> {
                val i = tools[m.optString("toolCallId")] ?: return false
                if (i >= rows.size) return false
                rows[i] = rows[i].copy(toolOutput = piContentText(m), streaming = false)
                return true
            }
            else -> return false
        }
    }
}

/** Why an assistant turn failed ("" when it did not), in plain words. */
internal fun piErrorText(m: JSONObject): String {
    if (m.optString("stopReason") != "error") return ""
    val raw = m.optString("errorMessage").trim()
    // Pi reports HTTP errors as: 503 "model is still downloading"
    val detail = Regex("^\\d{3} \"(.*)\"$").find(raw)?.groupValues?.get(1) ?: raw
    return "⚠ The model call failed" + if (detail.isNotEmpty()) ": $detail" else "."
}

/** The text blocks of a pi message, joined. */
internal fun piContentText(m: JSONObject): String {
    val content = m.optJSONArray("content") ?: return m.optString("content", "").trim()
    val parts = StringBuilder()
    for (i in 0 until content.length()) {
        val b = content.optJSONObject(i) ?: continue
        if (b.optString("type") == "text") parts.append(b.optString("text", "")).append('\n')
    }
    return parts.toString().trim()
}

/** The image blocks of a pi message (pictures sent inline to a bridge chat). */
internal fun piContentImages(m: JSONObject): List<ChatImage> {
    val content = m.optJSONArray("content") ?: return emptyList()
    return (0 until content.length()).mapNotNull { i ->
        val b = content.optJSONObject(i) ?: return@mapNotNull null
        if (b.optString("type") != "image") return@mapNotNull null
        val data = b.optString("data")
        if (data.isEmpty()) null else ChatImage(base64 = data, mimeType = b.optString("mimeType", "image/jpeg"))
    }
}

/** The argument that says what a tool call does, in preference order. */
private val SUMMARY_KEYS = listOf("command", "path", "file_path", "url", "query", "pattern", "prompt", "text")

/**
 * One line of a tool call's arguments: the command or path itself (not the
 * JSON around it), else the first text argument, else compact JSON.
 */
internal fun piArgsSummary(args: JSONObject?): String {
    if (args == null) return ""
    return try {
        val key = SUMMARY_KEYS.firstOrNull { args.opt(it) is String && args.optString(it).isNotBlank() }
            ?: args.keys().asSequence().firstOrNull { args.opt(it) is String && args.optString(it).isNotBlank() }
        val list = args.keys().asSequence().mapNotNull { args.optJSONArray(it) }.firstOrNull()
            ?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }?.takeIf { it.isNotEmpty() }
        val raw = when {
            key != null -> args.optString(key)
            list != null -> list.joinToString(", ")
            else -> args.toString().replace("\\/", "/")
        }
        val s = raw.replace(Regex("\\s+"), " ").trim()
        if (s.length > 160) s.take(160).trimEnd() + "…" else s
    } catch (_: Exception) {
        ""
    }
}
