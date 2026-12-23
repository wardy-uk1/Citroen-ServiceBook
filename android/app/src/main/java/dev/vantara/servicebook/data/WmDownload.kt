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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

data class WmProgress(val done: Int, val total: Int)

/** Starts, cancels and watches manual downloads. */
class WmDownloads(private val context: Context) {
    private fun name(root: String) = "wm-" + root.trim('/').replace('/', '_')

    fun download(root: String, title: String) {
        val req = OneTimeWorkRequestBuilder<WmDownloadWorker>().setInputData(workDataOf("root" to root, "title" to title)).build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(root), ExistingWorkPolicy.KEEP, req)
    }

    fun cancel(root: String) = WorkManager.getInstance(context).cancelUniqueWork(name(root))

    /** Progress while downloading, null otherwise. */
    fun progress(root: String): Flow<WmProgress?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name(root)).map { list ->
            val w = list.firstOrNull { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED } ?: return@map null
            WmProgress(w.progress.getInt("done", 0), w.progress.getInt("total", 0))
        }

    fun lastError(root: String): Flow<String?> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(name(root)).map { list ->
            list.firstOrNull { it.state == WorkInfo.State.FAILED }?.outputData?.getString("error")
        }
}

/**
 * Downloads one manual: its index, every chapter page, every page they list, and the
 * pictures and stylesheet those pages use. Four requests at a time with a short pause,
 * backing off when the site asks; an interrupted download carries on where it stopped.
 */
class WmDownloadWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private val app = ctx.applicationContext as ServiceBookApp

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(inputData.getString("title") ?: "", 0, 0)

    private fun foreground(title: String, done: Int, total: Int): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("packs", "Downloads", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(applicationContext, "packs")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Downloading $title")
            .setContentText(if (total > 0) "$done of $total pages and pictures" else "Finding the pages…")
            .setOngoing(true)
            .setProgress(total, done, total == 0)
            .build()
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(43, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(43, n)
    }

    private class Limited(msg: String) : IOException(msg)

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val root = inputData.getString("root") ?: return@withContext Result.failure()
        val title = inputData.getString("title") ?: root
        val site = app.workshop
        val store = site.store
        val dir = store.dir(root)
        try { setForeground(foreground(title, 0, 0)) } catch (_: Exception) {}

        /** One file, saved into [into]; retries politely when the site is busy. */
        suspend fun fetch(path: String, into: java.io.File): ByteArray? {
            if (store.has(into, path)) return null
            var wait = 15_000L
            repeat(4) { attempt ->
                val (body, mime, code) = try { site.downloadRaw(path) } catch (e: IOException) { Triple(null, "", -1) }
                when {
                    body != null -> { store.write(into, path, body, mime); return body }
                    code == 404 -> return null                   // a dead link in the manual: skip it
                    code == 429 || code == 403 || code == 503 || code == -1 || code >= 500 -> {
                        if (attempt == 3) throw Limited(if (code == -1) "Lost the connection" else "The site is limiting downloads right now (HTTP $code)")
                        delay(wait); wait *= 2
                    }
                    else -> throw IOException("The site answered $code for a page")
                }
            }
            return null
        }

        try {
            // 1. The index and chapter pages tell us every page in the manual.
            val index = fetch("${root}fullindex/", dir) ?: store.readIn(dir, "${root}fullindex/")
                ?: throw IOException("Couldn’t open the manual’s index")
            val indexHtml = String(index, Charsets.UTF_8)
            val pages = LinkedHashSet<String>(site.pagePaths(root, indexHtml))
            val assets = LinkedHashSet<String>(site.assetPaths(indexHtml))
            for (ch in site.chapterPaths(root, indexHtml)) {
                if (isStopped) throw IOException("Cancelled")
                val b = fetch(ch, dir) ?: store.readIn(dir, ch) ?: continue
                val html = String(b, Charsets.UTF_8)
                pages += site.pagePaths(root, html)
                assets += site.assetPaths(html)
                delay(150)
            }
            store.saveIndex(dir)

            // 2. Every page, then the pictures and stylesheet they use.
            val total = pages.size
            val done = AtomicInteger(0)
            val gate = Semaphore(4)
            suspend fun report() {
                val d = done.incrementAndGet()
                if (d % 20 == 0 || d == total) {
                    setProgress(workDataOf("done" to d, "total" to total + assets.size))
                    try { setForeground(foreground(title, d, total + assets.size)) } catch (_: Exception) {}
                    if (d % 100 == 0) store.saveIndex(dir)
                }
            }
            coroutineScope {
                pages.map { p ->
                    async {
                        gate.withPermit {
                            if (isStopped) throw IOException("Cancelled")
                            val b = fetch(p, dir) ?: store.readIn(dir, p)
                            if (b != null) synchronized(assets) { assets += site.assetPaths(String(b, Charsets.UTF_8)) }
                            report(); delay(120)
                        }
                    }
                }.awaitAll()
            }
            store.saveIndex(dir)
            coroutineScope {
                assets.toList().map { a ->
                    async {
                        gate.withPermit {
                            if (isStopped) throw IOException("Cancelled")
                            // manual pictures stay with the manual; the site's stylesheet and fonts are shared
                            val into = if (a.startsWith(root)) dir else store.shared
                            val b = fetch(a, into)
                            // the stylesheet's fonts and background pictures
                            if (b != null && a.substringBefore('?').endsWith(".css")) {
                                Regex("""url\(["']?(/[^)"']+)""").findAll(String(b, Charsets.UTF_8)).map { it.groupValues[1] }.distinct()
                                    .forEach { fetch(it, store.shared) }
                            }
                            report(); delay(60)
                        }
                    }
                }.awaitAll()
            }
            store.finish(dir, root, title, total)
            Result.success()
        } catch (e: Exception) {
            store.saveIndex(dir)     // keep what we have, so a retry carries on
            Result.failure(workDataOf("error" to (e.message ?: "Download failed")))
        }
    }
}
