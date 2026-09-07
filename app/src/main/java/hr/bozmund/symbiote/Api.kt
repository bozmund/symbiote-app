package hr.bozmund.symbiote

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Task model as returned by the orchestrator's /api/v1/tasks. */
data class Task(
    val id: String,
    val title: String,
    val state: String,
    val waiting: Boolean,
    val adoState: String?,
    val repo: String?,
    val plan: String?,
    val prUrl: String?,
    val published: Boolean,
    val prMerged: Boolean,
    val buildPhase: String?,
    val buildResult: String?,
    val devBuildResult: String?,
    val reviewSummary: String?,
    val commitMessage: String?,
    val prTitle: String?,
    val prBody: String?,
    val error: String?,
    val note: String?,
    val notDone: List<String>,
    val updated: String?,
) {
    companion object {
        fun fromJson(o: JSONObject): Task {
            val pub = o.optJSONObject("publishText") ?: JSONObject()
            val notDone = o.optJSONArray("notDone")?.let { a ->
                (0 until a.length()).map { a.getString(it) }
            } ?: emptyList()
            return Task(
                id = o.optString("id"),
                title = o.optString("title"),
                state = o.optString("state"),
                waiting = o.optBoolean("waiting"),
                adoState = o.opt("adoState") as? String,
                repo = o.opt("repo") as? String,
                plan = o.opt("plan") as? String,
                prUrl = o.opt("prUrl") as? String,
                published = o.optBoolean("published"),
                prMerged = o.optBoolean("prMerged"),
                buildPhase = o.opt("buildPhase") as? String,
                buildResult = o.opt("buildResult") as? String,
                devBuildResult = o.opt("devBuildResult") as? String,
                reviewSummary = o.opt("reviewSummary") as? String,
                commitMessage = pub.optStringOrNull("commitMessage"),
                prTitle = pub.optStringOrNull("prTitle"),
                prBody = pub.optStringOrNull("prBody"),
                error = o.opt("error") as? String,
                note = o.opt("note") as? String,
                notDone = notDone,
                updated = o.optString("updated"),
            )
        }
    }
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (isNull(key) || !has(key)) null else optString(key).ifEmpty { null }

/** Thin REST client for the orchestrator callback API. */
class Api(private val base: String, private val token: String) {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    // Blocking execute() on the main thread dies with NetworkOnMainThreadException
    // (and its null message renders as "API: null"), so every call hops to IO.
    private suspend fun request(path: String, method: String, body: String? = null): String =
        withContext(Dispatchers.IO) {
            val url = if (base.endsWith("/")) base.dropLast(1) else base
            val builder = Request.Builder().url("$url$path")
            if (token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
            builder.method(method, body?.toRequestBody("application/json".toMediaType())
                ?: if (method == "GET") null else "".toRequestBody("application/json".toMediaType()))
            http.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) throw ApiException(resp.code, text)
                text
            }
        }

    data class Health(val ok: Boolean, val shadow: Boolean, val simulate: Boolean, val tasks: Int)

    suspend fun health(): Health =
        JSONObject(request("/api/v1/health", "GET")).let {
            Health(it.optBoolean("ok"), it.optBoolean("shadow"), it.optBoolean("simulate"), it.optInt("tasks"))
        }

    suspend fun tasks(): List<Task> =
        JSONObject(request("/api/v1/tasks", "GET"))
            .getJSONArray("tasks")
            .let { a -> (0 until a.length()).map { Task.fromJson(a.getJSONObject(it)) } }

    suspend fun task(id: String): Task =
        Task.fromJson(JSONObject(request("/api/v1/tasks/$id", "GET")))

    suspend fun action(id: String, name: String): String {
        val resp = request("/api/v1/tasks/$id/$name", "POST")
        return JSONObject(resp).optString("state")
    }

    suspend fun sendCredentials(environment: String, username: String, password: String): Boolean {
        val body = JSONObject()
            .put("environment", environment)
            .put("username", username)
            .put("password", password)
        request("/api/v1/credentials/playwright", "POST", body.toString())
        return true
    }

    suspend fun tick(force: Boolean = false): Boolean {
        request("/api/v1/tick${if (force) "?force=1" else ""}", "POST")
        return true
    }
}

class ApiException(val code: Int, message: String) : Exception(message)
