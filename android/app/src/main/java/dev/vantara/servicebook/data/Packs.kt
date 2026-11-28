package dev.vantara.servicebook.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.vantara.servicebook.ServiceBookApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Offline model packs: a whole model's documentation, pictures and English
 * dictionary, downloaded once and kept on the device.
 */
class Packs(private val context: Context) {
    private val root = File(context.filesDir, "packs").apply { mkdirs() }
    private val _installed = MutableStateFlow(scan())
    /** repo → size in bytes, for every downloaded pack. */
    val installed: StateFlow<Map<String, Long>> = _installed

    private fun scan(): Map<String, Long> = root.listFiles().orEmpty()
        .filter { File(it, ".complete").exists() }
        .associate { it.name to (File(it, ".complete").readText().toLongOrNull() ?: 0L) }

    fun refresh() { _installed.value = scan() }

    fun dir(repo: String) = File(root, repo)

    /** The local copy of a data file, if this model is downloaded. */
    fun file(repo: String, path: String): File? {
        if (!_installed.value.containsKey(repo)) return null
        val f = File(dir(repo), path)
        return if (f.isFile) f else null
    }

    fun download(repo: String, name: String) {
        val req = OneTimeWorkRequestBuilder<PackWorker>()
            .setInputData(workDataOf("repo" to repo, "name" to name))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("pack-$repo", ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(repo: String) = WorkManager.getInstance(context).cancelUniqueWork("pack-$repo")

    fun delete(repo: String) {
        dir(repo).deleteRecursively()
        File(root, "$repo.partial").deleteRecursively()
        refresh()
    }

    /** Download progress in bytes, or null when no download is running. */
    fun progress(repo: String): Flow<Long?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow("pack-$repo").map { list ->
            val w = list.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
            when {
                w == null -> null
                w.state == WorkInfo.State.ENQUEUED -> 0L
                else -> w.progress.getLong("bytes", 0L)
            }
        }

    fun lastError(repo: String): Flow<String?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow("pack-$repo").map { list ->
            list.firstOrNull { it.state == WorkInfo.State.FAILED }?.outputData?.getString("error")
        }

    internal fun installFrom(repo: String, tmp: File, size: Long) {
        val dest = dir(repo)
        dest.deleteRecursively()
        if (!tmp.renameTo(dest)) throw IOException("Couldn't save the download")
        File(dest, ".complete").writeText(size.toString())
        refresh()
    }

    internal fun tempDir(repo: String) = File(root, "$repo.partial")
}

class PackWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app = ctx.applicationContext as ServiceBookApp

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(inputData.getString("name") ?: "", 0)

    private fun foreground(name: String, mb: Long): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("packs", "Downloads", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, "packs")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $name")
            .setContentText(if (mb > 0) "$mb MB so far" else "Starting…")
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(42, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(42, n)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repo = inputData.getString("repo") ?: return@withContext Result.failure()
        val name = inputData.getString("name") ?: repo
        try { setForeground(foreground(name, 0)) } catch (_: Exception) { /* not allowed right now – carry on */ }
        val packs = app.packs
        val tmp = packs.tempDir(repo).apply { deleteRecursively(); mkdirs() }
        try {
            val req = Request.Builder().url(Hosts.packZip(repo)).build()
            app.net.client.newBuilder().cache(null).build().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code})")
                val counting = CountingStream(resp.body!!.byteStream())
                var lastReport = 0L
                var written = 0L
                ZipInputStream(counting.buffered(1 shl 16)).use { zip ->
                    while (true) {
                        if (isStopped) throw IOException("Cancelled")
                        val e = zip.nextEntry ?: break
                        // Entries look like "ds-1ch5-main/data/docs/X.json"; keep only what the app uses.
                        val rel = e.name.substringAfter('/', "")
                        if (e.isDirectory || !rel.startsWith("data/")) continue
                        val path = rel.removePrefix("data/")
                        if (!wanted(path)) continue
                        val out = File(tmp, path)
                        if (!out.canonicalPath.startsWith(tmp.canonicalPath)) continue
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it, 1 shl 16) }
                        written += out.length()
                        if (counting.count - lastReport > 1_000_000) {
                            lastReport = counting.count
                            setProgress(workDataOf("bytes" to counting.count))
                            try { setForeground(foreground(name, counting.count / 1_000_000)) } catch (_: Exception) {}
                        }
                    }
                }
                if (written == 0L) throw IOException("The download was empty")
                packs.installFrom(repo, tmp, written)
            }
            Result.success()
        } catch (e: Exception) {
            tmp.deleteRecursively()
            Result.failure(workDataOf("error" to (e.message ?: "Download failed")))
        }
    }

    /** English only, to save space; pictures, documents and the function tree are all kept. */
    private fun wanted(path: String): Boolean = when {
        path.startsWith("dict/") -> path == "dict/en_GB.json"
        path.startsWith("search/") -> path.startsWith("search/en_GB/")
        else -> true
    }
}

private class CountingStream(private val inner: java.io.InputStream) : java.io.InputStream() {
    var count = 0L
        private set
    override fun read(): Int = inner.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) count += it }
    override fun close() = inner.close()
}
