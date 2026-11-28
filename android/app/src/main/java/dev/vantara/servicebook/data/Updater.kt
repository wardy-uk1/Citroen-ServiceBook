package dev.vantara.servicebook.data

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import dev.vantara.servicebook.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.IOException

/**
 * In-app updates from the GitHub releases of this repository.
 * Checks for a newer `android-v…` release, downloads its APK and hands it to Android's installer.
 * Updates install over the existing app because every release is signed with the same key.
 */
class Updater(private val context: Context, private val net: Net) {

    data class Release(val version: String, val notes: String, val apkUrl: String, val size: Long, val page: String) {
        /** The bullet points under "What's new" in the release notes. */
        val whatsNew: List<String>
            get() = notes.lineSequence()
                .dropWhile { !it.trim().startsWith("### What") }.drop(1)
                .takeWhile { !it.trim().startsWith("---") && !it.trim().startsWith("#") }
                .map { it.trim() }
                .filter { it.startsWith("- ") || it.startsWith("* ") }
                .map { it.drop(2).trim() }
                .filter { it.isNotEmpty() }
                .toList()
    }

    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** Only shown after a check the user asked for. */
        data object UpToDate : State
        data class Available(val release: Release) : State
        data class Downloading(val release: Release, val progress: Float) : State
        data class Ready(val release: Release, val apk: File) : State
        data class Failed(val message: String, val release: Release?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dir get() = File(context.cacheDir, "updates")

    val currentVersion: String = BuildConfig.VERSION_NAME

    /** Version the user said "Later" to; not offered again automatically until the app restarts. */
    private var dismissed: String? = null

    /**
     * Looks for a newer release. Automatic checks ([manual] = false) run at most every few hours
     * and stay silent when there is nothing new or no connection.
     */
    suspend fun check(manual: Boolean) {
        val s = _state.value
        if (s is State.Checking || s is State.Downloading) return
        if (!manual) {
            if (s is State.Available || s is State.Ready) return
            val last = prefs.getLong(KEY_LAST_CHECK, 0)
            if (System.currentTimeMillis() - last < AUTO_INTERVAL_MS) {
                // Still show an update found by an earlier check.
                cachedRelease()?.let {
                    if (isNewer(it.version, currentVersion) && it.version != dismissed) _state.value = State.Available(it)
                }
                return
            }
        }
        _state.value = State.Checking
        _state.value = try {
            val latest = withContext(Dispatchers.IO) { fetchLatest() }
            prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()
            if (latest != null && isNewer(latest.version, currentVersion)) {
                saveRelease(latest)
                if (manual || latest.version != dismissed) State.Available(latest) else State.Idle
            } else {
                withContext(Dispatchers.IO) { dir.deleteRecursively() }
                if (manual) State.UpToDate else State.Idle
            }
        } catch (e: Exception) {
            if (manual) State.Failed(message(e, "Couldn’t check for updates."), null) else State.Idle
        }
    }

    /** Downloads the APK of [release]; on success the state becomes [State.Ready]. */
    suspend fun download(release: Release) {
        if (_state.value is State.Downloading) return
        _state.value = State.Downloading(release, 0f)
        _state.value = try {
            val file = withContext(Dispatchers.IO) { fetchApk(release) }
            State.Ready(release, file)
        } catch (e: Exception) {
            State.Failed(message(e, "The download didn’t finish."), release)
        }
    }

    /** Opens Android's install screen for a downloaded APK. */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Hides the update card; an automatic check won't offer the same version again this session. */
    fun dismiss() {
        when (val s = _state.value) {
            is State.Available -> dismissed = s.release.version
            is State.Ready -> dismissed = s.release.version
            is State.Failed -> dismissed = s.release?.version ?: dismissed
            else -> {}
        }
        _state.value = State.Idle
    }

    private fun fetchLatest(): Release? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases?per_page=20")
            .header("Accept", "application/vnd.github+json")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .build()
        val body = net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}.")
            r.body!!.string()
        }
        val list = JSONArray(body)
        for (i in 0 until list.length()) {
            val rel = list.getJSONObject(i)
            if (rel.optBoolean("draft") || rel.optBoolean("prerelease")) continue
            val tag = rel.optString("tag_name")
            if (!tag.startsWith(TAG_PREFIX)) continue
            val assets = rel.optJSONArray("assets") ?: continue
            for (j in 0 until assets.length()) {
                val a = assets.getJSONObject(j)
                if (a.optString("name").endsWith(".apk")) {
                    return Release(
                        version = tag.removePrefix(TAG_PREFIX),
                        notes = rel.optString("body"),
                        apkUrl = a.getString("browser_download_url"),
                        size = a.optLong("size"),
                        page = rel.optString("html_url"),
                    )
                }
            }
        }
        return null
    }

    private fun fetchApk(release: Release): File {
        dir.deleteRecursively()
        dir.mkdirs()
        val out = File(dir, "ServiceBook-${release.version}.apk")
        val part = File(dir, out.name + ".part")
        val req = Request.Builder().url(release.apkUrl).cacheControl(CacheControl.FORCE_NETWORK).build()
        net.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("Download failed (${r.code}).")
            val body = r.body!!
            val total = body.contentLength().takeIf { it > 0 } ?: release.size
            var done = 0L
            var lastShown = 0f
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val p = (done.toFloat() / total).coerceIn(0f, 1f)
                            if (p - lastShown >= 0.01f) {
                                lastShown = p
                                _state.value = State.Downloading(release, p)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("The download was cut short.")
        }
        if (!part.renameTo(out)) throw IOException("Couldn’t save the update.")
        return out
    }

    private fun saveRelease(r: Release) {
        prefs.edit()
            .putString("v", r.version).putString("notes", r.notes).putString("url", r.apkUrl)
            .putLong("size", r.size).putString("page", r.page)
            .apply()
    }

    private fun cachedRelease(): Release? {
        val v = prefs.getString("v", null) ?: return null
        val url = prefs.getString("url", null) ?: return null
        return Release(v, prefs.getString("notes", "") ?: "", url, prefs.getLong("size", 0), prefs.getString("page", "") ?: "")
    }

    private fun message(e: Exception, fallback: String) = when (e) {
        is java.net.UnknownHostException -> "No internet connection."
        else -> e.message?.takeIf { it.isNotBlank() } ?: fallback
    }

    companion object {
        const val REPO = "wardy-uk1/Citroen-ServiceBook"
        const val TAG_PREFIX = "android-v"
        private const val KEY_LAST_CHECK = "lastCheck"
        private const val AUTO_INTERVAL_MS = 6L * 60 * 60 * 1000

        /** True when version [a] (e.g. "1.0.10") is newer than [b] (e.g. "1.0.9"). */
        fun isNewer(a: String, b: String): Boolean {
            val x = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val y = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
                if (d != 0) return d > 0
            }
            return false
        }
    }
}
