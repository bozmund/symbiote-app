package hr.bozmund.symbiote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * "Sign in with GitHub" through GitHub's device flow, for the "Symbiote
 * updater" GitHub App (Contents: read-only on this repository only):
 *  1. [start] asks GitHub for a device code and a short user code;
 *  2. the user enters the user code at github.com/login/device;
 *  3. [awaitApproval] polls until GitHub hands out the tokens.
 * GitHub App user tokens expire after 8 hours and come with a refresh token
 * (valid 6 months); [validAccessToken] refreshes them. Device-flow tokens are
 * refreshed with the client ID alone, so the app holds no client secret.
 */
class GitHubAuth(
    private val transport: Transport,
    private val clientId: String = CLIENT_ID,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** POSTs a form and returns GitHub's JSON reply (errors included). */
    fun interface Transport {
        fun post(url: String, form: Map<String, String>): JSONObject
    }

    interface TokenStore {
        fun loadGitHub(): Tokens?
        fun saveGitHub(tokens: Tokens)
        fun clearGitHub()
    }

    data class DeviceCode(
        val deviceCode: String,
        val userCode: String,
        val verificationUri: String,
        val expiresInSec: Int,
        val intervalSec: Int,
    )

    /** Expiry times are epoch milliseconds; 0 means "does not expire". */
    data class Tokens(
        val access: String,
        val accessExpiresAt: Long,
        val refresh: String?,
        val refreshExpiresAt: Long,
    )

    sealed interface Poll {
        data object Pending : Poll
        data class SlowDown(val intervalSec: Int) : Poll
        data class Done(val tokens: Tokens) : Poll
        data class Failed(val message: String) : Poll
    }

    class AuthException(message: String) : Exception(message)

    val configured: Boolean get() = clientId.isNotBlank()

    suspend fun start(): DeviceCode {
        val o = call(DEVICE_CODE_URL, mapOf("client_id" to clientId))
        val err = o.optString("error")
        if (err.isNotEmpty()) throw AuthException(describe(err, o))
        return DeviceCode(
            deviceCode = o.getString("device_code"),
            userCode = o.getString("user_code"),
            verificationUri = o.optString("verification_uri").ifEmpty { "https://github.com/login/device" },
            expiresInSec = o.optInt("expires_in", 900),
            intervalSec = o.optInt("interval", 5),
        )
    }

    suspend fun poll(code: DeviceCode): Poll {
        val o = call(
            TOKEN_URL,
            mapOf("client_id" to clientId, "device_code" to code.deviceCode, "grant_type" to DEVICE_GRANT),
        )
        return when (val err = o.optString("error")) {
            "" -> Poll.Done(tokensFrom(o))
            "authorization_pending" -> Poll.Pending
            "slow_down" -> Poll.SlowDown(o.optInt("interval", code.intervalSec + 5))
            else -> Poll.Failed(describe(err, o))
        }
    }

    /** Polls at GitHub's pace (slowing down when told to) until approved, denied or expired. */
    suspend fun awaitApproval(code: DeviceCode, sleep: suspend (Long) -> Unit = { delay(it) }): Tokens {
        var interval = code.intervalSec.coerceAtLeast(1)
        val deadline = now() + code.expiresInSec * 1000L
        while (now() < deadline) {
            sleep(interval * 1000L)
            when (val p = poll(code)) {
                Poll.Pending -> Unit
                is Poll.SlowDown -> interval = maxOf(p.intervalSec, interval + 5)
                is Poll.Done -> return p.tokens
                is Poll.Failed -> throw AuthException(p.message)
            }
        }
        throw AuthException("The code expired before it was approved. Start again.")
    }

    suspend fun refresh(refreshToken: String): Tokens {
        val o = call(
            TOKEN_URL,
            mapOf("client_id" to clientId, "grant_type" to "refresh_token", "refresh_token" to refreshToken),
        )
        val err = o.optString("error")
        if (err.isNotEmpty()) throw AuthException(describe(err, o))
        return tokensFrom(o)
    }

    /**
     * A usable access token, refreshed when it is about to expire. Null when
     * signed out, or when the sign-in has lapsed (then the stored tokens are
     * cleared and the user signs in again). A network failure is thrown and
     * leaves the stored tokens alone.
     */
    suspend fun validAccessToken(store: TokenStore): String? {
        val t = store.loadGitHub() ?: return null
        val nowMs = now()
        if (t.accessExpiresAt == 0L || nowMs < t.accessExpiresAt - REFRESH_MARGIN_MS) return t.access
        val refreshToken = t.refresh
        if (refreshToken == null || (t.refreshExpiresAt != 0L && nowMs >= t.refreshExpiresAt)) {
            store.clearGitHub()
            return null
        }
        val fresh = try {
            refresh(refreshToken)
        } catch (_: AuthException) {
            store.clearGitHub()
            return null
        }
        store.saveGitHub(fresh)
        return fresh.access
    }

    private suspend fun call(url: String, form: Map<String, String>): JSONObject =
        withContext(Dispatchers.IO) { transport.post(url, form) }

    private fun tokensFrom(o: JSONObject): Tokens {
        val access = o.optString("access_token")
        if (access.isEmpty()) throw AuthException("GitHub returned no access token.")
        val t = now()
        val expires = o.optLong("expires_in", 0)
        val refreshExpires = o.optLong("refresh_token_expires_in", 0)
        return Tokens(
            access = access,
            accessExpiresAt = if (expires > 0) t + expires * 1000 else 0,
            refresh = o.optString("refresh_token").ifEmpty { null },
            refreshExpiresAt = if (refreshExpires > 0) t + refreshExpires * 1000 else 0,
        )
    }

    private fun describe(err: String, o: JSONObject): String = when (err) {
        "access_denied" -> "Sign-in was cancelled on GitHub."
        "expired_token" -> "The code expired before it was approved. Start again."
        "device_flow_disabled" -> "Device sign-in is not enabled for the GitHub App."
        "incorrect_client_credentials" -> "This build's GitHub client ID is not valid."
        "bad_refresh_token" -> "The GitHub sign-in expired. Sign in again."
        else -> o.optString("error_description").ifEmpty { "GitHub: $err" }
    }

    companion object {
        /** Client ID of the "Symbiote updater" GitHub App. Public, not a secret. */
        const val CLIENT_ID = "Iv23liM8CwaQbyf388pi"
        const val DEVICE_CODE_URL = "https://github.com/login/device/code"
        const val TOKEN_URL = "https://github.com/login/oauth/access_token"
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
        private const val REFRESH_MARGIN_MS = 5 * 60_000L

        fun okHttpTransport(http: OkHttpClient) = Transport { url, form ->
            val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
            val req = Request.Builder().url(url).header("Accept", "application/json").post(body).build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (text.isBlank()) throw IOException("GitHub: HTTP ${resp.code}")
                JSONObject(text)
            }
        }

        /** The signed-in account's login name (GET /user). */
        suspend fun fetchLogin(http: OkHttpClient, token: String): String = withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("GitHub: HTTP ${resp.code}")
                JSONObject(resp.body?.string().orEmpty()).optString("login")
            }
        }
    }
}
