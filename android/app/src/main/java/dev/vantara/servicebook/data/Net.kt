package dev.vantara.servicebook.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

object Hosts {
    const val OWNER = "citroen-documentation-modern-backup"
    const val DATA = "https://$OWNER.github.io/"
    fun dataUrl(repo: String, path: String) = "$DATA$repo/data/$path"
    /** Whole dataset as one zip, straight from the GitHub repository (not the website). */
    fun packZip(repo: String) = "https://codeload.github.com/$OWNER/$repo/zip/refs/heads/main"
}

class Net(context: Context) {
    val client: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(File(context.cacheDir, "http"), 400L * 1024 * 1024))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** GET with the HTTP cache; when the network fails, fall back to whatever is cached. */
    fun getBytes(url: String): ByteArray {
        val req = Request.Builder().url(url).build()
        try {
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful) return r.body!!.bytes()
                if (r.code == 404) throw NotFound(url)
            }
        } catch (e: NotFound) {
            throw e
        } catch (e: IOException) {
            // offline – try the cache below
        }
        val cached = req.newBuilder().cacheControl(CacheControl.FORCE_CACHE).build()
        client.newCall(cached).execute().use { r ->
            if (r.isSuccessful) return r.body!!.bytes()
        }
        throw IOException("No connection, and this hasn't been downloaded yet.")
    }
}

class NotFound(url: String) : IOException("Not found: ${url.substringAfterLast('/')}")

/**
 * Reads documentation files for a model: from its offline pack when downloaded,
 * otherwise from the internet (with an HTTP cache).
 */
class DataSource(private val net: Net, private val packs: Packs) {
    fun bytesBlocking(repo: String, path: String): ByteArray {
        val local = packs.file(repo, path)
        if (local != null) return local.readBytes()
        return net.getBytes(Hosts.dataUrl(repo, path))
    }

    suspend fun bytes(repo: String, path: String): ByteArray = withContext(Dispatchers.IO) { bytesBlocking(repo, path) }

    suspend fun text(repo: String, path: String): String = String(bytes(repo, path), Charsets.UTF_8)
}
