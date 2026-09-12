package hr.bozmund.symbiote

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Self-update from the private repo's GitHub releases:
 *  - CI starts every release's notes with `versionCode: N` (and
 *    `versionName: x.y.z`); releases without that line are ignored;
 *  - [UpdateCheck.pickUpdate] offers only a build strictly newer than the
 *    installed one, so the same or an older build is never offered;
 *  - [download] fetches the APK through the release-asset API with the
 *    GitHub sign-in token;
 *  - [install] checks the downloaded APK (package and versionCode) once more,
 *    then hands it to the system installer (one user confirmation).
 *
 * Crash tracking: [noteStart] is called at process start; if the previous
 * run never reached its "alive" checkpoint (15 s up), it counts as a crash.
 */
object Updater {
    private const val REPO = "bozmund/symbiote-app"
    private const val ALIVE_DELAY_MS = 15_000L
    private const val PREFS = "update"

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /** The newest offered update found by the last check (null: none). */
    val available = MutableStateFlow<UpdateCheck.Release?>(null)

    fun installedVersionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    fun installedVersionName(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"

    /** Releases that carry a versionCode, newest first as GitHub lists them. */
    suspend fun releases(ghToken: String): List<UpdateCheck.Release> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases?per_page=30")
            .header("Authorization", "Bearer $ghToken")
            .header("Accept", "application/vnd.github+json")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub: HTTP ${resp.code}")
            UpdateCheck.parseReleases(resp.body?.string() ?: "[]")
        }
    }

    /** Checks GitHub and records the result in [available]. */
    suspend fun check(context: Context, ghToken: String): UpdateCheck.Release? {
        val update = UpdateCheck.pickUpdate(releases(ghToken), installedVersionCode(context))
        available.value = update
        return update
    }

    /** Download [release]'s APK to cacheDir/apks; onProgress(0..100). */
    suspend fun download(
        context: Context,
        ghToken: String,
        release: UpdateCheck.Release,
        onProgress: (Int) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "apks").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // never keep an old build around
        val dest = File(dir, "symbiote-app-${release.versionCode}.apk")
        // The asset API answers with a redirect to a signed download URL;
        // OkHttp drops the Authorization header when it leaves api.github.com.
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/assets/${release.assetId}")
            .header("Authorization", "Bearer $ghToken")
            .header("Accept", "application/octet-stream")
            .build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("download: HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("empty response body")
            val total = body.contentLength()
            val tmp = File(dir, dest.name + ".part")
            tmp.outputStream().use { out ->
                val input = body.byteStream()
                val buf = ByteArray(64 * 1024)
                var got = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    got += n
                    if (total > 0) onProgress(((got * 100) / total).toInt())
                }
            }
            if (!tmp.renameTo(dest)) throw IOException("could not move $tmp into place")
        }
        dest
    }

    /**
     * Opens the system installer for [apk] after checking that it is this app
     * and strictly newer than what is installed. Throws with the reason otherwise.
     */
    fun install(context: Context, apk: File) {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0)
        UpdateCheck.rejectApk(info?.packageName, info?.longVersionCode, context.packageName, installedVersionCode(context))
            ?.let { reason ->
                apk.delete()
                throw IOException(reason)
            }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        })
    }

    /** Consecutive bad starts (previous run crashed). 0 when healthy. */
    fun noteStart(context: Context): Int {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val version = installedVersionCode(context)
        val crashes = UpdateCheck.nextCrashCount(
            previous = p.getInt("crash_count", 0),
            wasAlive = p.getBoolean("alive", false),
            aliveVersion = p.getLong("alive_version", -1),
            current = version,
        )
        p.edit().putInt("crash_count", crashes).putBoolean("alive", true).putLong("alive_version", version).apply()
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

/** The version rules, free of Android types so unit tests can run them on the JVM. */
object UpdateCheck {
    data class Release(
        val tag: String,
        val versionCode: Long,
        val versionName: String,
        val assetId: Long,
        val assetName: String,
        val publishedAt: String,
    )

    private val NOTES_CODE = Regex("(?m)^\\s*versionCode:\\s*(\\d+)\\s*$")
    private val NOTES_NAME = Regex("(?m)^\\s*versionName:\\s*(\\S+)\\s*$")

    /**
     * Crash count after a start. A run that ended within the first seconds
     * counts as a crash, unless the app was updated in between (installing an
     * update ends the old run too); a clean previous run resets the count.
     */
    fun nextCrashCount(previous: Int, wasAlive: Boolean, aliveVersion: Long, current: Long): Int = when {
        aliveVersion != current -> 0
        wasAlive -> previous + 1
        else -> 0
    }

    fun versionCodeFromNotes(body: String?): Long? =
        body?.let { NOTES_CODE.find(it)?.groupValues?.get(1)?.toLongOrNull() }

    fun parseReleases(json: String): List<Release> {
        val arr = JSONArray(json)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            if (o.optBoolean("draft")) return@mapNotNull null
            val body = o.optString("body")
            val code = versionCodeFromNotes(body) ?: return@mapNotNull null
            val assets = o.optJSONArray("assets") ?: return@mapNotNull null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { a ->
                val name = a.optString("name")
                name.startsWith("symbiote-app-") && name.endsWith(".apk")
            } ?: return@mapNotNull null
            Release(
                tag = o.optString("tag_name"),
                versionCode = code,
                versionName = NOTES_NAME.find(body)?.groupValues?.get(1) ?: o.optString("tag_name"),
                assetId = apk.getLong("id"),
                assetName = apk.optString("name"),
                publishedAt = o.optString("published_at"),
            )
        }
    }

    /** The newest release strictly newer than [installed]; never the same or an older build. */
    fun pickUpdate(releases: List<Release>, installed: Long): Release? =
        releases.filter { it.versionCode > installed }.maxByOrNull { it.versionCode }

    /** Why a downloaded APK must not be installed, or null when it is fine. */
    fun rejectApk(packageName: String?, versionCode: Long?, expectedPackage: String, installed: Long): String? = when {
        packageName == null || versionCode == null -> "The download is not a readable APK."
        packageName != expectedPackage -> "The download is a different app ($packageName)."
        versionCode <= installed -> "The download is not newer than the installed version."
        else -> null
    }
}
