package uk.deprec.drsmobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Full local copies of tracks. A finished copy is played instead of streaming and is
 * deleted automatically once that track has been played to the end.
 */
class Downloads(private val context: Context) {
    private val dir = File(context.filesDir, "downloads").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val wm get() = WorkManager.getInstance(context)
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    fun file(path: String) = File(dir, sha1(path) + "." + Paths.ext(path).ifEmpty { "bin" })
    fun partFile(path: String) = File(file(path).path + ".part")
    fun isDownloaded(path: String) = file(path).exists()

    /** All paths that are downloaded or queued, newest first. */
    fun all(): List<String> = prefs.all.keys.sortedDescending()

    fun enqueue(paths: Collection<String>) {
        for (p in paths) {
            if (isDownloaded(p)) continue
            prefs.edit().putString(p, file(p).name).apply()
            val req = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(workDataOf(KEY_PATH to p))
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.SECONDS)
                .addTag(TAG)
                .addTag("p:$p")
                .build()
            wm.enqueueUniqueWork(workName(p), ExistingWorkPolicy.KEEP, req)
        }
        _version.value++
    }

    fun delete(path: String) {
        wm.cancelUniqueWork(workName(path))
        file(path).delete()
        partFile(path).delete()
        prefs.edit().remove(path).apply()
        _version.value++
    }

    internal fun completed() { _version.value++ }

    /** Remove downloads nobody played within 30 days, and leftovers that are no longer tracked. */
    fun cleanup() {
        val cutoff = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        for (p in all()) { val f = file(p); if (f.exists() && f.lastModified() < cutoff) delete(p) }
        val known = all().map { file(it).name }.toSet()
        dir.listFiles()?.forEach { f -> if (f.name.removeSuffix(".part") !in known) f.delete() }
    }

    /** path → progress 0..1 for running/queued downloads. */
    val progress: Flow<Map<String, Float>> = wm.getWorkInfosByTagFlow(TAG).map { infos ->
        infos.filter { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
            .mapNotNull { wi ->
                val path = wi.progress.getString(KEY_PATH) ?: wi.tags.firstOrNull { it.startsWith("p:") }?.substring(2)
                path?.let { it to wi.progress.getFloat(KEY_PROGRESS, 0f) }
            }.toMap()
    }

    companion object {
        const val TAG = "dl"
        const val KEY_PATH = "path"
        const val KEY_PROGRESS = "p"
        fun workName(path: String) = "dl:$path"
        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

class DownloadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val app get() = applicationContext as DrsApp

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val path = inputData.getString(Downloads.KEY_PATH) ?: return@withContext Result.failure()
        val dl = app.downloads
        val target = dl.file(path)
        if (target.exists()) return@withContext Result.success()
        runCatching { setForeground(foregroundInfo(path, 0)) }
        val part = dl.partFile(path)
        try {
            val have = if (part.exists()) part.length() else 0L
            val req = Request.Builder().url(app.http.url(path)).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
            app.http.client.newCall(req).execute().use { r ->
                if (r.code == 416) { part.renameTo(target); return@use }
                if (r.code !in 200..299) {
                    return@withContext if (r.code in 400..499) Result.failure() else Result.retry()
                }
                val append = r.code == 206
                val total = (r.body!!.contentLength().takeIf { it > 0 }?.let { it + if (append) have else 0 }) ?: -1L
                RandomAccessFile(part, "rw").use { raf ->
                    if (!append) raf.setLength(0)
                    raf.seek(if (append) have else 0)
                    val buf = ByteArray(64 * 1024)
                    var done = if (append) have else 0L
                    var lastPct = -1
                    r.body!!.byteStream().use { input ->
                        while (isActive) {
                            val n = input.read(buf)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    setProgress(workDataOf(Downloads.KEY_PATH to path, Downloads.KEY_PROGRESS to done.toFloat() / total))
                                    if (pct % 5 == 0) runCatching { setForeground(foregroundInfo(path, pct)) }
                                }
                            }
                        }
                    }
                    if (!isActive) return@withContext Result.retry()
                    if (total > 0 && done < total) throw IOException("short read $done/$total")
                }
                part.renameTo(target)
            }
            dl.completed()
            Result.success()
        } catch (e: IOException) {
            if (runAttemptCount > 50) Result.failure() else Result.retry()
        }
    }

    private fun foregroundInfo(path: String, pct: Int): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val n = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_radio)
            .setContentTitle("Downloading")
            .setContentText(TrackInfo.of(path).title)
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val id = 1000 + (path.hashCode() and 0xffff)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(id, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else ForegroundInfo(id, n)
    }

    companion object { const val CHANNEL = "downloads" }
}
