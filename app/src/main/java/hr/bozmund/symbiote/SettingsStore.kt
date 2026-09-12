package hr.bozmund.symbiote

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The app's secrets, encrypted at rest: the Pi bridge bearer token and the
 * GitHub sign-in (access + refresh token, used only to read this app's releases).
 */
class SettingsStore private constructor(context: Context) : GitHubAuth.TokenStore {
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        "symbiote-settings",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private val _piBase = MutableStateFlow(prefs.getString(KEY_PI_BASE, DEFAULT_PI_BASE) ?: DEFAULT_PI_BASE)
    private val _piToken = MutableStateFlow(prefs.getString(KEY_PI_TOKEN, "") ?: "")
    private val _githubLogin = MutableStateFlow(
        if (prefs.contains(KEY_GH_ACCESS)) prefs.getString(KEY_GH_LOGIN, "") ?: "" else "",
    )
    private val _githubSignedIn = MutableStateFlow(prefs.contains(KEY_GH_ACCESS))
    val piBaseFlow: StateFlow<String> = _piBase.asStateFlow()
    val piTokenFlow: StateFlow<String> = _piToken.asStateFlow()
    val githubLoginFlow: StateFlow<String> = _githubLogin.asStateFlow()
    val githubSignedInFlow: StateFlow<Boolean> = _githubSignedIn.asStateFlow()

    fun setPiBase(value: String) {
        val clean = value.trim().trimEnd('/')
        prefs.edit().putString(KEY_PI_BASE, clean).apply()
        _piBase.value = clean
    }

    fun setPiToken(value: String) {
        val clean = value.trim()
        prefs.edit().putString(KEY_PI_TOKEN, clean).apply()
        _piToken.value = clean
    }

    override fun loadGitHub(): GitHubAuth.Tokens? {
        val access = prefs.getString(KEY_GH_ACCESS, null) ?: return null
        return GitHubAuth.Tokens(
            access = access,
            accessExpiresAt = prefs.getLong(KEY_GH_ACCESS_EXP, 0),
            refresh = prefs.getString(KEY_GH_REFRESH, null),
            refreshExpiresAt = prefs.getLong(KEY_GH_REFRESH_EXP, 0),
        )
    }

    override fun saveGitHub(tokens: GitHubAuth.Tokens) {
        prefs.edit()
            .putString(KEY_GH_ACCESS, tokens.access)
            .putLong(KEY_GH_ACCESS_EXP, tokens.accessExpiresAt)
            .putString(KEY_GH_REFRESH, tokens.refresh)
            .putLong(KEY_GH_REFRESH_EXP, tokens.refreshExpiresAt)
            .apply()
        _githubSignedIn.value = true
    }

    fun setGitHubLogin(login: String) {
        prefs.edit().putString(KEY_GH_LOGIN, login).apply()
        _githubLogin.value = login
    }

    override fun clearGitHub() {
        prefs.edit()
            .remove(KEY_GH_ACCESS)
            .remove(KEY_GH_ACCESS_EXP)
            .remove(KEY_GH_REFRESH)
            .remove(KEY_GH_REFRESH_EXP)
            .remove(KEY_GH_LOGIN)
            .apply()
        _githubSignedIn.value = false
        _githubLogin.value = ""
    }

    companion object {
        const val DEFAULT_PI_BASE = "http://100.102.154.63:8096"
        private const val KEY_PI_BASE = "pi_base"
        private const val KEY_PI_TOKEN = "pi_token"
        private const val KEY_GH_ACCESS = "gh_access"
        private const val KEY_GH_ACCESS_EXP = "gh_access_exp"
        private const val KEY_GH_REFRESH = "gh_refresh"
        private const val KEY_GH_REFRESH_EXP = "gh_refresh_exp"
        private const val KEY_GH_LOGIN = "gh_login"

        @Volatile private var instance: SettingsStore? = null
        fun getInstance(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context).also { instance = it }
            }
    }
}
