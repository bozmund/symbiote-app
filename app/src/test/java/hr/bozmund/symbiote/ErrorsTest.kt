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
    fun otherErrorsKeepTheirMessage() {
        assertEquals("Sign-in was cancelled on GitHub.", friendlyError(GitHubAuth.AuthException("Sign-in was cancelled on GitHub.")))
    }
}
