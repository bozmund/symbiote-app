package hr.bozmund.symbiote

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Server URL + API token, kept in EncryptedSharedPreferences (hardware-backed
 * where available). The token is the same value the ntfy action buttons carry;
 * on mony it lives in ~/.config/ado-orchestrator/token (provisioned by
 * scripts/provision-app-token.sh).
 */
class SettingsStore private constructor(context: Context) {
    // security-crypto 1.1.0-alpha: the old string-based ANDROID_KEYSTORE
    // constant is private — build a MasterKey object instead.
    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    // create() returns the SharedPreferences interface in this version.
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context.applicationContext,
        "symbiote-settings",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private val _base = MutableStateFlow(prefs.getString(KEY_BASE, DEFAULT_BASE) ?: DEFAULT_BASE)
    private val _token = MutableStateFlow(prefs.getString(KEY_TOKEN, "") ?: "")
    private val _ghToken = MutableStateFlow(prefs.getString(KEY_GH_TOKEN, "") ?: "")
    private val _piBase = MutableStateFlow(prefs.getString(KEY_PI_BASE, DEFAULT_PI_BASE) ?: DEFAULT_PI_BASE)
    private val _piToken = MutableStateFlow(prefs.getString(KEY_PI_TOKEN, "") ?: "")
    val baseFlow: StateFlow<String> = _base.asStateFlow()
    val tokenFlow: StateFlow<String> = _token.asStateFlow()
    val ghTokenFlow: StateFlow<String> = _ghToken.asStateFlow()
    val piBaseFlow: StateFlow<String> = _piBase.asStateFlow()
    val piTokenFlow: StateFlow<String> = _piToken.asStateFlow()

    fun setBase(value: String) {
        prefs.edit().putString(KEY_BASE, value.trim()).apply()
        _base.value = value.trim()
    }

    fun setToken(value: String) {
        prefs.edit().putString(KEY_TOKEN, value.trim()).apply()
        _token.value = value.trim()
    }

    fun setGhToken(value: String) {
        prefs.edit().putString(KEY_GH_TOKEN, value.trim()).apply()
        _ghToken.value = value.trim()
    }

    fun setPiBase(value: String) {
        prefs.edit().putString(KEY_PI_BASE, value.trim()).apply()
        _piBase.value = value.trim()
    }

    fun setPiToken(value: String) {
        prefs.edit().putString(KEY_PI_TOKEN, value.trim()).apply()
        _piToken.value = value.trim()
    }

    companion object {
        const val DEFAULT_BASE = "http://100.102.154.63:8095"
        const val DEFAULT_PI_BASE = "http://100.102.154.63:8096"
        private const val KEY_BASE = "server_base"
        private const val KEY_TOKEN = "api_token"
        private const val KEY_GH_TOKEN = "github_token"
        private const val KEY_PI_BASE = "pi_base"
        private const val KEY_PI_TOKEN = "pi_token"

        @Volatile private var instance: SettingsStore? = null

        fun getInstance(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context).also { instance = it }
            }
    }
}
