package hr.bozmund.symbiote

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The app's settings, encrypted at rest: the Pi bridge URL and bearer token. */
class SettingsStore private constructor(context: Context) {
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

    private val _piBase = MutableStateFlow(
        (prefs.getString(KEY_PI_BASE, DEFAULT_PI_BASE) ?: DEFAULT_PI_BASE).takeUnless { it == OLD_TAILSCALE_BASE } ?: DEFAULT_PI_BASE,
    )
    private val _piToken = MutableStateFlow(prefs.getString(KEY_PI_TOKEN, "") ?: "")
    val piBaseFlow: StateFlow<String> = _piBase.asStateFlow()
    val piTokenFlow: StateFlow<String> = _piToken.asStateFlow()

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

    companion object {
        /** mony through Pangolin (Tailscale is gone from the phone). */
        const val DEFAULT_PI_BASE = "http://symbiote.internal:8096"
        /** The old Tailscale default: a phone still on it moves to [DEFAULT_PI_BASE]. */
        private const val OLD_TAILSCALE_BASE = "http://100.102.154.63:8096"
        private const val KEY_PI_BASE = "pi_base"
        private const val KEY_PI_TOKEN = "pi_token"

        @Volatile private var instance: SettingsStore? = null
        fun getInstance(context: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(context).also { instance = it }
            }
    }
}
