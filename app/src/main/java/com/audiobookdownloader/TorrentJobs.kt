package com.audiobookdownloader

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import androidx.work.*
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import org.libtorrent4j.TorrentInfo

internal data class TorrentJob(val hash: String, val title: String, val magnet: String, val number: String,
                              val unmetered: Boolean, val workId: UUID)

internal object TorrentJobs {
    private val hashFormat = Regex("[0-9a-f]{40}")
    private fun root(c: Context) = File(c.noBackupFilesDir.canonicalFile,"bittorrent").also {
        require(it.canonicalFile == it)
    }
    private val edits = Mutex()
    // A worker finishing cancellation and its successor must never write the same payload concurrently.
    private val locks = Array(16) { Mutex() }
    fun lock(hash: String) = locks[hash.first().digitToInt(16)]
    fun folder(c: Context, hash: String): File {
        require(hashFormat.matches(hash))
        return File(root(c),hash)
    }
    fun checkedPayload(c: Context, file: File): File {
        val path = file.canonicalFile
        val relative = path.relativeTo(root(c).canonicalFile).path.split('/')
        require(path == file.absoluteFile && relative.size >= 3 && hashFormat.matches(relative[0]) &&
            relative[1] == "payload" && path.isFile) { "Файл вне папки загрузки" }
        return path
    }
    fun atomic(target: File, bytes: ByteArray) {
        val store = AtomicFile(target)
        val out = store.startWrite()
        try { out.write(bytes); store.finishWrite(out) }
        catch (error: Throwable) { store.failWrite(out); throw error }
    }
    fun read(dir: File): TorrentJob {
        val data = JSONObject(AtomicFile(File(dir,"job.json")).readFully().decodeToString())
        return TorrentJob(dir.name,data.getString("title"),data.getString("magnet"),data.getString("number"),
            data.getBoolean("unmetered"),UUID.fromString(data.getString("work")))
    }
    fun list(c: Context): List<TorrentJob> = root(c).listFiles().orEmpty().filter { hashFormat.matches(it.name) }
        .mapNotNull { runCatching { read(it) }.getOrNull() }.sortedBy { it.title }
    suspend fun add(c: Context, title: String, magnet: String, number: String, uri: Uri?, unmetered: Boolean) =
        withContext(Dispatchers.IO) {
            val bytes = uri?.let {
                SharedAudioInputs.validate(c,it)
                TorrentEngine.readMetadata(requireNotNull(c.contentResolver.openInputStream(it)) { "Файл недоступен" })
            }
            val info = bytes?.let { TorrentInfo(it) }
            val hash = info?.infoHash()?.toHex()?.lowercase() ?: TorrentEngine.magnetHash(magnet)
            val dir = folder(c,hash)
            if (info != null) TorrentEngine.tracks(info,File(dir,"payload"))
            edits.withLock {
                require(dir.isDirectory || dir.mkdirs()) { "Не удалось создать папку задания" }
                val job = TorrentJob(hash,title.ifBlank { info?.name() ?: "Раздача " + hash.take(10) }.take(200),
                    magnet,number,unmetered,UUID.randomUUID())
                val wm = WorkManager.getInstance(c)
                val old = runCatching { read(dir) }.getOrNull()
                val state = old?.let { wm.getWorkInfoById(it.workId).get()?.state }
                if (state != null && !state.isFinished) return@withLock
                val editionFile = File(dir,"edition")
                if (editionFile.isFile) {
                    val edition = editionFile.readText()
                    if (SharedAudioStore.library(c).any { it.editionId == edition }) return@withLock
                    check(editionFile.delete())
                }
                if (bytes != null) atomic(File(dir,"book.torrent"),bytes)
                enqueue(c,dir,job)
            }
        }
    suspend fun resume(c: Context, job: TorrentJob) = withContext(Dispatchers.IO) {
        edits.withLock {
            val dir = folder(c,job.hash)
            val current = read(dir)
            val state = WorkManager.getInstance(c).getWorkInfoById(current.workId).get()?.state
            if (current.workId == job.workId && (state == null || state.isFinished)) enqueue(c,dir,job.copy(workId=UUID.randomUUID()))
        }
    }
    private fun enqueue(c: Context, dir: File, job: TorrentJob) {
        val request = OneTimeWorkRequestBuilder<TorrentWorker>().setId(job.workId)
            .setInputData(workDataOf("hash" to job.hash))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if(job.unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build()
        val data = JSONObject().put("work",job.workId.toString()).put("title",job.title).put("magnet",job.magnet)
            .put("number",job.number).put("unmetered",job.unmetered)
        atomic(File(dir,"job.json"),data.toString().encodeToByteArray())
        WorkManager.getInstance(c).enqueueUniqueWork("bt-" + job.hash,ExistingWorkPolicy.KEEP,request).result.get()
    }
    suspend fun remove(c: Context, job: TorrentJob) = withContext(Dispatchers.IO) {
        edits.withLock {
            val dir = folder(c,job.hash)
            if (!dir.exists() || read(dir).workId != job.workId) return@withLock
            WorkManager.getInstance(c).cancelWorkById(job.workId).result.get()
            lock(job.hash).withLock { check(dir.deleteRecursively()) { "Не удалось очистить загрузку" } }
        }
    }
}
