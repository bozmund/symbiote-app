package hr.bozmund.symbiote

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

/** Claims a short-lived QR pairing code. The bridge token is never in the QR. */
object Pairing {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun claim(context: Context, raw: String) = withContext(Dispatchers.IO) {
        val uri = URI(raw)
        require(uri.scheme == "symbiote" && uri.host == "pair") { "This is not a Symbiote pairing QR." }
        val params = uri.rawQuery.orEmpty().split("&").associate {
            val pair = it.split("=", limit = 2)
            java.net.URLDecoder.decode(pair[0], "UTF-8") to java.net.URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
        }
        val bridge = params["bridge"]?.trimEnd('/') ?: error("Pairing QR has no bridge address.")
        val code = params["code"] ?: error("Pairing QR has no code.")
        val parsedBridge = URI(bridge)
        require(parsedBridge.scheme in listOf("http", "https") && parsedBridge.host != null) { "Unsafe bridge address." }
        val body = JSONObject().put("code", code).toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("$bridge/pairings/claim").post(body).build()
        http.newCall(request).execute().use { response ->
            val payload = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException(JSONObject(payload).optString("error", "pairing request failed"))
            val answer = JSONObject(payload)
            val returnedBase = answer.getString("base").trimEnd('/')
            val token = answer.getString("token")
            require(returnedBase == bridge && token.length >= 32) { "Invalid pairing response." }
            SettingsStore.getInstance(context).setPiBase(returnedBase)
            SettingsStore.getInstance(context).setPiToken(token)
        }
    }
}
