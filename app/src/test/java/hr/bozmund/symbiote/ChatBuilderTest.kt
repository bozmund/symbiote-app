package hr.bozmund.symbiote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBuilderTest {
    private fun entry(id: String, ts: String, message: String) =
        JSONObject("""{"type":"message","id":"$id","timestamp":"$ts","message":$message}""")

    private fun user(text: String) = """{"role":"user","content":[{"type":"text","text":"$text"}]}"""

    @Test
    fun historyIsSortedAndToolResultsAttachToTheirCard() {
        val arr = JSONArray()
        // pi lists entries from the leaf back towards the root
        arr.put(entry("c", "2026-01-01T00:00:03Z", """{"role":"toolResult","toolCallId":"t1","content":[{"type":"text","text":"ok"}]}"""))
        arr.put(entry("b", "2026-01-01T00:00:02Z", """{"role":"assistant","content":[{"type":"text","text":"Let me look."},{"type":"toolCall","id":"t1","name":"bash","arguments":{"command":"ls"}}]}"""))
        arr.put(entry("a", "2026-01-01T00:00:01Z", user("hi")))
        val m = ChatBuilder().apply { addHistory(arr) }.messages
        assertEquals(listOf("user", "assistant", "tool"), m.map { it.role })
        assertEquals(listOf("a:u", "b:0", "b:1"), m.map { it.key })
        assertEquals("Let me look.", m[1].text)
        assertEquals("ok", m[2].toolOutput)
        assertFalse(m[2].streaming)
    }

    @Test
    fun liveEntriesAppendAndRepeatsAreIgnored() {
        val b = ChatBuilder()
        val call = entry("x", "t", """{"role":"assistant","content":[{"type":"toolCall","id":"t9","name":"read","arguments":{}}]}""")
        assertTrue(b.add(call))
        assertTrue(b.messages.last().streaming)
        assertFalse(b.add(call))
        assertEquals(1, b.messages.size)
        assertTrue(b.add(entry("y", "t", """{"role":"toolResult","toolCallId":"t9","content":[{"type":"text","text":"done"}]}""")))
        assertFalse(b.messages.last().streaming)
        assertEquals("done", b.messages.last().toolOutput)
    }

    @Test
    fun echoedUserMessageIsNotDuplicated() {
        val b = ChatBuilder()
        val row = b.echo("continue")
        assertFalse(b.add(entry("u1", "t", user("continue"))))
        assertEquals(listOf(row.key), b.messages.map { it.key })
        // The same text sent again later is a new message.
        assertTrue(b.add(entry("u2", "t", user("continue"))))
        assertEquals(2, b.messages.size)
    }

    @Test
    fun otherEntryTypesAreSkippedAndCompactionIsNoted() {
        val b = ChatBuilder()
        assertFalse(b.add(JSONObject("""{"type":"model_change","id":"m"}""")))
        assertTrue(b.add(JSONObject("""{"type":"compaction","id":"k"}""")))
        assertEquals("note", b.messages.single().role)
    }

    @Test
    fun toolSummaryShowsTheCommandNotJson() {
        assertEquals("cd /home/jan && ls", piArgsSummary(org.json.JSONObject().put("command", "cd /home/jan &&\n ls").put("timeout", 60)))
        assertEquals("/etc/hosts", piArgsSummary(org.json.JSONObject().put("path", "/etc/hosts").put("offset", 3)))
        assertEquals("{\"n\":3}", piArgsSummary(org.json.JSONObject().put("n", 3)))
    }

    @Test
    fun failedModelCallsShowTheReasonOnce() {
        val err = JSONObject().put("role", "assistant").put("content", JSONArray())
            .put("stopReason", "error").put("errorMessage", "503 \"basalt is still downloading\"")
        val b = ChatBuilder()
        b.addHistory(JSONArray().put(JSONObject().put("type", "message").put("id", "a").put("message", err))
            .put(JSONObject().put("type", "message").put("id", "b").put("message", err)))
        assertEquals(1, b.messages.size)
        assertEquals("⚠ The model call failed: basalt is still downloading", b.messages[0].text)
    }
}
