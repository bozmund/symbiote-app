package hr.bozmund.symbiote

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Self-update for the private-repo app:
 *  - the GitHub token in Settings must be able to read bozmund/symbiote-app
 *    (a fine-grained read-only PAT with Contents: Read on that one repo is
 *    enough);
 *  - [releases] asks the API for the newest releases (tag "build-<sha>");
 *  - [download] fetches the APK asset (progress in %);
 *  - [install] hands it to the system installer (one user confirmation).
 *
 * Crash tracking: [noteStart] is called at process start; if the previous
 * run never reached its "alive" checkpoint (15 s up), it crashed, and a
 * consecutive counter grows. The UI offers a one-tap rollback to the
 * previous release when the counter is nonzero. (A system kill while
 * running also counts as a crash — acceptable false positive for a
 * personal app.)
 */
object Updater {
    private const val REPO = "bozmund/symbiote-app"
    private const val ALIVE_DELAY_MS = 15_000L
    private const val PREFS = "update"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    data class Release(val tag: String, val apkUrl: String, val publishedAt: String)

    /** Download the signed build staged on Mony's authenticated bridge. */
    suspend fun downloadFromBridge(context: Context, bridge: String, token: String,
                                   onProgress: (Int) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "apks").apply { mkdirs() }
        val dest = File(dir, "symbiote-latest.apk")
        val req = Request.Builder().url(bridge.trimEnd('/') + "/app/latest.apk")
            .header("Authorization", "Bearer $token").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("Mony update: HTTP ${resp.code}")
            val body = resp.body ?: throw Exception("empty update response")
            val total = body.contentLength()
            val tmp = File(dir, dest.name + ".part")
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024); var got = 0L
                while (true) {
                    val n = body.byteStream().read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n); got += n
                    if (total > 0) onProgress(((got * 100) / total).toInt())
                }
            }
            if (!tmp.renameTo(dest)) throw Exception("could not stage update")
        }
        dest
    }

    /** Newest releases first. (suspend: the blocking execute() must not run on the main thread.) */
    suspend fun releases(ghToken: String, count: Int = 3): List<Release> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases?per_page=$count")
            .header("Authorization", "Bearer $ghToken")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw Exception("GitHub: HTTP ${resp.code}")
            val arr = JSONArray(resp.body?.string() ?: "[]")
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val assets = o.optJSONArray("assets") ?: JSONArray()
                val apk = (0 until assets.length()).firstNotNullOfOrNull { j ->
                    val a = assets.getJSONObject(j)
                    val name = a.optString("name")
                    if (name.startsWith("symbiote-app-") && name.endsWith(".apk"))
                        a.optString("browser_download_url") else null
                } ?: throw Exception("no APK asset in ${o.optString("tag_name")}")
                Release(o.optString("tag_name"), apk, o.optString("published_at"))
            }
        }
    }

    /** Download [url] to cacheDir/apks/<tag>.apk; onProgress(0..100). */
    suspend fun download(context: Context, ghToken: String, url: String, tag: String,
                         onProgress: (Int) -> Unit): File {
        return withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "apks").apply { mkdirs() }
            val dest = File(dir, "symbiote-app-$tag.apk")
            val req = Request.Builder().url(url).header("Authorization", "Bearer $ghToken").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw Exception("download: HTTP ${resp.code}")
                val body = resp.body ?: throw Exception("empty response body")
                val total = body.contentLength()
                val tmp = File(dir, dest.name + ".part")
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var got = 0L
                    while (true) {
                        val n = body.byteStream().read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        got += n
                        if (total > 0) onProgress(((got * 100) / total).toInt())
                    }
                }
                if (!tmp.renameTo(dest)) throw Exception("could not move $tmp into place")
            }
            dest
        }
    }

    /** Launch the system package installer for a downloaded APK. */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    /** Consecutive bad starts (previous run crashed). 0 when healthy. */
    fun noteStart(context: Context): Int {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val crashed = p.getBoolean("alive", false)
        val crashes = p.getInt("crash_count", 0) + if (crashed) 1 else 0
        p.edit().putInt("crash_count", crashes).putBoolean("alive", true).apply()
        Handler(Looper.getMainLooper()).postDelayed({
            p.edit().putBoolean("alive", false).apply()
        }, ALIVE_DELAY_MS)
        return crashes
    }

    fun clearCrashCount(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt("crash_count", 0).apply()
    }

    fun crashCount(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("crash_count", 0)
}
