package hr.bozmund.symbiote

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBuilderImagesTest {
    private fun userEntry(id: String, vararg blocks: JSONObject) = JSONObject()
        .put("type", "message")
        .put("id", id)
        .put("timestamp", "2026-01-01T00:00:00Z")
        .put("message", JSONObject().put("role", "user").put("content", JSONArray().apply { blocks.forEach { put(it) } }))

    private fun text(t: String) = JSONObject().put("type", "text").put("text", t)
    private fun image(data: String, mime: String) = JSONObject().put("type", "image").put("data", data).put("mimeType", mime)

    private val upload = "0b8f3c3e-1111-2222-3333-444455556666.jpg"
    private val path = "/var/lib/pi-bridge/uploads/$upload"

    @Test
    fun inlineImagesInUserMessages() {
        val b = ChatBuilder()
        assertTrue(b.add(userEntry("u", text("what is this?"), image("QUJD", "image/png"))))
        val row = b.messages.single()
        assertEquals("what is this?", row.text)
        assertEquals(listOf(ChatImage(base64 = "QUJD", mimeType = "image/png")), row.images)
    }

    @Test
    fun konsoleAttachmentLinesBecomePictures() {
        val b = ChatBuilder()
        assertTrue(b.add(userEntry("k", text("see\n" + ImageAttach.attachmentLine(path)))))
        val row = b.messages.single()
        assertEquals("see", row.text)
        assertEquals(listOf(ChatImage(uploadId = upload)), row.images)
    }

    @Test
    fun anEchoWithPicturesIsNotShownTwice() {
        val b = ChatBuilder()
        val echo = b.echo("see", listOf(ChatImage(uploadId = upload)))
        assertFalse(b.add(userEntry("k", text("see\n" + ImageAttach.attachmentLine(path)))))
        assertEquals(listOf(echo.key), b.messages.map { it.key })
    }
}
