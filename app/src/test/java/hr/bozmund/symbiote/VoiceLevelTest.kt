package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceLevelTest {
    @Test
    fun peakLevelReadsSigned16BitSamples() {
        assertEquals(0, VoiceModel.peakLevel(ByteArray(8)))
        // 0x7fff, then -32768 (0x8000), little-endian
        assertEquals(32768, VoiceModel.peakLevel(byteArrayOf(0xff.toByte(), 0x7f, 0x00, 0x80.toByte())))
        assertEquals(300, VoiceModel.peakLevel(byteArrayOf(0x2c, 0x01)))
    }
}
