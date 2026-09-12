package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalTextTest {
    @Test
    fun padsDividersAndBlankRunsAreTidied() {
        val divider = "─".repeat(40)
        val short = "─".repeat(24)
        assertEquals(
            "a\n\n$short\nb",
            tidyTerminalText("a   \n\n\n$divider\n$divider\nb\n\n"),
        )
    }
}
