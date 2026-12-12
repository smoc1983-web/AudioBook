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
                              val unmetered: Boolean, val workId: UUID, val selected: Set<String>? = null) {
    val key: String get() = TorrentJobs.selectionKey(hash,selected)
}

internal object TorrentJobs {
    data class Edition(val title:String,val id:String,val slot:Int=-1)
    fun editions(dir:File):List<Edition> {
        val file=File(dir,"editions.json")
        if(!file.isFile) return File(dir,"edition").takeIf{it.isFile}?.readText()?.takeIf{it.isNotBlank()}
            ?.let{listOf(Edition("",it))}.orEmpty()
        val rows=org.json.JSONArray(AtomicFile(file).readFully().decodeToString())
        require(rows.length()<=TorrentEngine.maxBooks)
        return (0 until rows.length()).map { i ->
            val row=rows.getJSONObject(i)
            Edition(row.getString("title"),row.getString("id"),row.optInt("slot",-1))
        }
    }
    fun saveEditions(dir:File,values:List<Edition>) {
        require(values.size<=TorrentEngine.maxBooks)
        val rows=org.json.JSONArray()
        values.forEach { rows.put(JSONObject().put("title",it.title).put("id",it.id).put("slot",it.slot)) }
        atomic(File(dir,"editions.json"),rows.toString().encodeToByteArray())
    }
    fun completedGroups(c:Context,dir:File,groups:List<TorrentEngine.BookGroup>):MutableMap<Int,Edition> {
        val saved=editions(dir)
        val ready=sortedMapOf<Int,Edition>()
        if(saved.isEmpty())return ready
        val library=SharedAudioStore.library(c).associateBy { it.editionId }
        for((i,entry) in saved.withIndex()) {
            // Previous releases persisted a consecutive prefix in torrent group order.
            val slot=if(entry.slot==-1)i else entry.slot
            val group=groups.getOrNull(slot) ?: continue
            val book=library[entry.id] ?: continue
            if(SharedAudioStore.completeForTracks(c,book,group.tracks))ready[slot]=entry.copy(title=book.title,slot=slot)
        }
        return ready
    }

    private val hashFormat = Regex("[0-9a-f]{40}")
    private val keyFormat = Regex("[0-9a-f]{40}(-[0-9a-f]{64})?")
    fun selectionKey(hash: String, selected: Set<String>?): String {
        require(hashFormat.matches(hash))
        if (selected == null) return hash
        require(selected.isNotEmpty() && selected.size <= TorrentEngine.maxAudioFiles && selected.all {
            it.length in 1..2048 && it.none { c -> c.isISOControl() || c == '\\' } &&
                it.split('/').none { part -> part.isEmpty() || part == "." || part == ".." }
        }) { "Некорректный выбор файлов" }
        return hash + "-" + ChapterIdentity.hash(selected.sorted().joinToString("\u0000"))
    }
    private fun root(c: Context) = File(c.noBackupFilesDir.canonicalFile,"bittorrent").also {
        require(it.canonicalFile == it)
    }
    private val edits = Mutex()
    // A worker finishing cancellation and its successor must never write the same payload concurrently.
    private val locks = Array(16) { Mutex() }
    fun lock(hash: String) = locks[hash.first().digitToInt(16)]
    fun folder(c: Context, hash: String): File {
        require(keyFormat.matches(hash))
        return File(root(c),hash)
    }
    fun checkedPayload(c: Context, file: File): File {
        val path = file.canonicalFile
        val relative = path.relativeTo(root(c).canonicalFile).path.split('/')
        require(path == file.absoluteFile && relative.size >= 3 && keyFormat.matches(relative[0]) &&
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
        val selected = data.optJSONArray("selected")?.let { rows ->
            (0 until rows.length()).map { rows.getString(it) }.toSet()
        }
        val job = TorrentJob(dir.name.substringBefore('-'),data.getString("title"),data.getString("magnet"),data.getString("number"),
            data.getBoolean("unmetered"),UUID.fromString(data.getString("work")),selected)
        require(job.key == dir.name) { "Выбор файлов не совпадает с заданием" }
        return job
    }
    fun list(c: Context): List<TorrentJob> = root(c).listFiles().orEmpty().filter { keyFormat.matches(it.name) }
        .mapNotNull { runCatching { read(it) }.getOrNull() }.sortedBy { it.title }
    suspend fun add(c: Context, title: String, magnet: String, number: String, uri: Uri?, unmetered: Boolean, selected: Set<String>? = null, savedMetadata: ByteArray? = null) =
        withContext(Dispatchers.IO) {
            require(uri==null || savedMetadata==null)
            val bytes = savedMetadata ?: uri?.let {
                SharedAudioInputs.validate(c,it)
                TorrentEngine.readMetadata(requireNotNull(c.contentResolver.openInputStream(it)) { "Файл недоступен" })
            }
            val info = bytes?.let { require(it.size in 1..TorrentEngine.maxMetadata); TorrentInfo(it) }
            if(info!=null && magnet.isNotBlank())require(info.infoHash().toHex().equals(TorrentEngine.magnetHash(magnet),true))
            val hash = info?.infoHash()?.toHex()?.lowercase() ?: TorrentEngine.magnetHash(magnet)
            val dir = folder(c,selectionKey(hash,selected))
            if (info != null) TorrentEngine.tracks(info,File(dir,"payload"),selected,enforceLimit=selected!=null)
            edits.withLock {
                require(dir.isDirectory || dir.mkdirs()) { "Не удалось создать папку задания" }
                val job = TorrentJob(hash,title.ifBlank { info?.name() ?: "Раздача " + hash.take(10) }.take(200),
                    magnet,number,unmetered,UUID.randomUUID(),selected)
                val wm = WorkManager.getInstance(c)
                val old = runCatching { read(dir) }.getOrNull()
                val state = old?.let { wm.getWorkInfoById(it.workId).get()?.state }
                if (state != null && !state.isFinished) return@withLock
                val editionFile = File(dir,"edition")
                if (editionFile.isFile) {
                    val storedInfo=info ?: File(dir,"book.torrent").takeIf { it.isFile }?.let { TorrentInfo(it) }
                    if(storedInfo!=null && storedInfo.infoHash().toHex().equals(hash,true)) {
                        val groups=TorrentEngine.groups(job.title,TorrentEngine.tracks(storedInfo,File(dir,"payload"),selected))
                        if(completedGroups(c,dir,groups).size==groups.size)return@withLock
                    }
                    check(editionFile.delete())
                }
                if (bytes != null) atomic(File(dir,"book.torrent"),bytes)
                enqueue(c,dir,job)
            }
        }
    suspend fun resume(c: Context, job: TorrentJob) = withContext(Dispatchers.IO) {
        edits.withLock {
            val dir = folder(c,job.key)
            val current = read(dir)
            val state = WorkManager.getInstance(c).getWorkInfoById(current.workId).get()?.state
            if (current.workId == job.workId && (state == null || state.isFinished)) enqueue(c,dir,job.copy(workId=UUID.randomUUID()))
        }
    }
    private fun enqueue(c: Context, dir: File, job: TorrentJob) {
        val request = OneTimeWorkRequestBuilder<TorrentWorker>().setId(job.workId)
            .setInputData(workDataOf("hash" to job.key))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if(job.unmetered) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,30,TimeUnit.SECONDS).build()
        val data = JSONObject().put("work",job.workId.toString()).put("title",job.title).put("magnet",job.magnet)
            .put("number",job.number).put("unmetered",job.unmetered)
        job.selected?.let { data.put("selected",org.json.JSONArray(it.sorted())) }
        atomic(File(dir,"job.json"),data.toString().encodeToByteArray())
        WorkManager.getInstance(c).enqueueUniqueWork("bt-" + job.key,ExistingWorkPolicy.KEEP,request).result.get()
    }
    suspend fun remove(c: Context, job: TorrentJob) = withContext(Dispatchers.IO) {
        edits.withLock {
            val dir = folder(c,job.key)
            if (!dir.exists() || read(dir).workId != job.workId) return@withLock
            WorkManager.getInstance(c).cancelWorkById(job.workId).result.get()
            lock(job.key).withLock { check(dir.deleteRecursively()) { "Не удалось очистить загрузку" } }
        }
    }
}
