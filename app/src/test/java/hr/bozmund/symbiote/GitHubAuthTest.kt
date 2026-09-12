package hr.bozmund.symbiote

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubAuthTest {
    private class FakeGitHub(vararg replies: String) : GitHubAuth.Transport {
        val calls = ArrayList<Pair<String, Map<String, String>>>()
        private val queue = ArrayDeque(replies.toList())
        override fun post(url: String, form: Map<String, String>): JSONObject {
            calls += url to form
            return JSONObject(queue.removeFirst())
        }
    }

    private class MemoryStore(var tokens: GitHubAuth.Tokens?) : GitHubAuth.TokenStore {
        var cleared = false
        override fun loadGitHub() = tokens
        override fun saveGitHub(tokens: GitHubAuth.Tokens) { this.tokens = tokens }
        override fun clearGitHub() { tokens = null; cleared = true }
    }

    private val deviceReply =
        """{"device_code":"dc","user_code":"ABCD-1234","verification_uri":"https://github.com/login/device","expires_in":900,"interval":5}"""
    private val tokenReply =
        """{"access_token":"ghu_new","expires_in":28800,"refresh_token":"ghr_new","refresh_token_expires_in":15897600,"token_type":"bearer"}"""

    @Test
    fun deviceFlowWaitsAtGitHubsPaceUntilApproved() = runBlocking {
        var clock = 1_000_000L
        val gh = FakeGitHub(deviceReply, """{"error":"authorization_pending"}""", """{"error":"slow_down","interval":10}""", tokenReply)
        val auth = GitHubAuth(gh, "Iv1.test", now = { clock })
        val code = auth.start()
        assertEquals("ABCD-1234", code.userCode)
        val sleeps = ArrayList<Long>()
        val t = auth.awaitApproval(code) { ms -> sleeps += ms; clock += ms }
        assertEquals(listOf(5_000L, 5_000L, 10_000L), sleeps)
        assertEquals("ghu_new", t.access)
        assertEquals("ghr_new", t.refresh)
        assertEquals(clock + 28_800_000L, t.accessExpiresAt)
        assertEquals(GitHubAuth.DEVICE_GRANT, gh.calls[1].second["grant_type"])
        assertTrue(gh.calls.all { it.second["client_id"] == "Iv1.test" })
        assertFalse(gh.calls.any { "client_secret" in it.second })
    }

    @Test
    fun deniedSignInStops() = runBlocking {
        var clock = 0L
        val auth = GitHubAuth(FakeGitHub(deviceReply, """{"error":"access_denied"}"""), "Iv1.test", now = { clock })
        val code = auth.start()
        val e = runCatching { auth.awaitApproval(code) { clock += it } }.exceptionOrNull()
        assertTrue(e is GitHubAuth.AuthException)
        assertEquals("Sign-in was cancelled on GitHub.", e!!.message)
    }

    @Test
    fun codeExpiresWhenNeverApproved() = runBlocking {
        var clock = 0L
        val short = """{"device_code":"dc","user_code":"X","expires_in":10,"interval":5}"""
        val pending = """{"error":"authorization_pending"}"""
        val auth = GitHubAuth(FakeGitHub(short, pending, pending), "Iv1.test", now = { clock })
        val code = auth.start()
        val e = runCatching { auth.awaitApproval(code) { clock += it } }.exceptionOrNull()
        assertTrue(e is GitHubAuth.AuthException)
    }

    @Test
    fun freshTokenIsUsedWithoutCallingGitHub() = runBlocking {
        val gh = FakeGitHub()
        val store = MemoryStore(GitHubAuth.Tokens("ghu_ok", 10_000_000L, "ghr", 99_000_000L))
        assertEquals("ghu_ok", GitHubAuth(gh, "Iv1.test", now = { 1_000L }).validAccessToken(store))
        assertTrue(gh.calls.isEmpty())
    }

    @Test
    fun expiredTokenIsRefreshedWithoutASecret() = runBlocking {
        val gh = FakeGitHub(tokenReply)
        val store = MemoryStore(GitHubAuth.Tokens("ghu_old", 1_000L, "ghr_old", 99_000_000L))
        assertEquals("ghu_new", GitHubAuth(gh, "Iv1.test", now = { 5_000L }).validAccessToken(store))
        assertEquals("ghu_new", store.tokens?.access)
        val form = gh.calls.single().second
        assertEquals("refresh_token", form["grant_type"])
        assertEquals("ghr_old", form["refresh_token"])
        assertFalse("client_secret" in form)
    }

    @Test
    fun lapsedSignInIsCleared() = runBlocking {
        val gh = FakeGitHub()
        val store = MemoryStore(GitHubAuth.Tokens("ghu_old", 1_000L, "ghr_old", 2_000L))
        assertNull(GitHubAuth(gh, "Iv1.test", now = { 5_000L }).validAccessToken(store))
        assertTrue(store.cleared)
        assertTrue(gh.calls.isEmpty())
    }

    @Test
    fun rejectedRefreshSignsOut() = runBlocking {
        val store = MemoryStore(GitHubAuth.Tokens("ghu_old", 1_000L, "ghr_old", 99_000_000L))
        val auth = GitHubAuth(FakeGitHub("""{"error":"bad_refresh_token"}"""), "Iv1.test", now = { 5_000L })
        assertNull(auth.validAccessToken(store))
        assertTrue(store.cleared)
    }
}
