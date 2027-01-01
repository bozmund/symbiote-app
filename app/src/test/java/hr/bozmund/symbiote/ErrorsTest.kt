package hr.bozmund.symbiote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.net.UnknownHostException

class ErrorsTest {
    @Test
    fun networkFailuresReadAsPlainWords() {
        assertTrue(friendlyError(UnknownHostException("github.com")).startsWith("The phone can't reach github.com"))
        assertTrue(friendlyError(ConnectException("refused"), "mony").contains("mony"))
    }

    @Test
    fun connectFailuresSayWhatToDo() {
        val base = "http://symbiote.internal:8096"
        assertTrue(connectFailure(Exception("x"), 401, base).contains("Pair the phone again"))
        assertTrue(connectFailure(UnknownHostException("symbiote.internal"), null, base).startsWith("Can't find symbiote.internal"))
        assertTrue(connectFailure(ConnectException("refused"), null, base).contains(base))
    }

    @Test
    fun otherErrorsKeepTheirMessage() {
        assertEquals("boom", friendlyError(IllegalStateException("boom")))
    }
}
