package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageAttachTest {
    @Test
    fun scaledSizeKeepsTheAspectAndNeverUpscales() {
        assertEquals(1600 to 1200, ImageAttach.scaledSize(4000, 3000))
        assertEquals(1200 to 1600, ImageAttach.scaledSize(3000, 4000))
        assertEquals(800 to 600, ImageAttach.scaledSize(800, 600))
        assertEquals(1600 to 1, ImageAttach.scaledSize(10000, 2))
        assertEquals(0 to 0, ImageAttach.scaledSize(0, 5))
    }

    @Test
    fun attachmentLinesRoundTrip() {
        val path = "/var/lib/pi-bridge/uploads/0b8f3c3e-1111-2222-3333-444455556666.jpg"
        val text = "Look at this\n" + ImageAttach.attachmentLine(path)
        assertEquals("Look at this" to listOf("0b8f3c3e-1111-2222-3333-444455556666.jpg"), ImageAttach.splitAttachments(text))
        assertEquals("plain text" to emptyList<String>(), ImageAttach.splitAttachments("plain text"))
    }

    @Test
    fun defaultMessageForPictureOnlySends() {
        assertEquals("See the attached image.", ImageAttach.defaultMessage(1))
        assertEquals("See the attached images.", ImageAttach.defaultMessage(3))
    }
}
