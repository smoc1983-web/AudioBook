package com.audiobookdownloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import java.io.File
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import org.libtorrent4j.TorrentInfo

class TorrentWorker(c: Context, params: WorkerParameters): CoroutineWorker(c,params) {
    private val context = applicationContext

    private fun notification(title: String, status: String): ForegroundInfo {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = "bittorrent_downloads"
        if (Build.VERSION.SDK_INT >= 26)
            manager.createNotificationChannel(NotificationChannel(channel,"Загрузки BitTorrent",NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(context,0,Intent(context,TorrentActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = NotificationCompat.Builder(context,channel).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText(status).setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open).build()
        val key = 0x42000000 or (id.hashCode() and 0xffffff)
        return if (Build.VERSION.SDK_INT >= 29) ForegroundInfo(key,note,ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else ForegroundInfo(key,note)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val hash = inputData.getString("hash") ?: return@withContext Result.failure()
        val dir = TorrentJobs.folder(context,hash)
        try {
            TorrentJobs.lock(hash).withLock {
                val job = TorrentJobs.read(dir)
                if (job.key != hash || job.workId != id) return@withLock Result.failure()
                var lastNote = ""
                suspend fun report(message: String) {
                    if (message == lastNote) return
                    lastNote = message
                    setProgress(workDataOf("status" to message))
                    setForeground(notification(job.title,message))
                }
                report("Получение метаданных раздачи")
                val meta = File(dir,"book.torrent")
                val payload = File(dir,"payload")
                if (!meta.isFile) {
                    val direct = if (job.number.isEmpty()) null else runCatching {
                        RutorCatalog.metadata(job.number).takeIf { TorrentInfo(it).infoHash().toHex().equals(job.hash,true) }
                    }.getOrNull()
                    currentCoroutineContext().ensureActive()
                    val temp = File(dir,"metadata").apply { check(isDirectory || mkdir()) }
                    val bytes = direct ?: TorrentEngine.metadata(job.magnet,temp)
                    TorrentJobs.atomic(meta,bytes)
                }
                val info = TorrentInfo(meta)
                require(info.infoHash().toHex().equals(job.hash,true)) { "Хеш раздачи изменился" }
                val audio = TorrentEngine.tracks(info,payload,job.selected)
                val title = if (job.title.startsWith("Раздача ") && info.name().isNotBlank()) info.name() else job.title
                val groups=TorrentEngine.groups(title,audio)
                val editions=TorrentJobs.completedGroups(context,dir,groups)
                val missing=groups.withIndex().filter { it.index !in editions }
                if(missing.isNotEmpty()) TorrentEngine.download(info,payload,missing.flatMap { it.value.tracks }) { done,total,peers ->
                    report("Загружено ${100*done/total}% · участников $peers")
                }
                for((index,group) in missing) {
                    currentCoroutineContext().ensureActive()
                    report("Добавление книги ${index+1}/${groups.size} в библиотеку")
                    val inputs = group.tracks.map { track ->
                        val file = TorrentJobs.checkedPayload(context,File(payload,track.path))
                        require(file.length() == track.size) { "Один из файлов загружен не полностью" }
                        SharedAudioInput(Uri.EMPTY,SharedAudioRules.label(file.name),track.size,file)
                    }
                    val imported = SharedAudioStore.import(context,inputs,group.title,SharedImportCancellation()) { _,_-> }
                    editions[index] = TorrentJobs.Edition(imported.book.title,imported.book.edition,index)
                    TorrentJobs.saveEditions(dir,editions.values.toList())
                }
                TorrentJobs.atomic(File(dir,"edition"),editions.getValue(0).id.encodeToByteArray())
                payload.deleteRecursively()
                File(dir,"metadata").deleteRecursively()
                Result.success(workDataOf("edition" to editions.getValue(0).id))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: IOException) {
            if (runAttemptCount < 5) Result.retry() else failure(e.message)
        } catch (error: LinkageError) {
            failure("Движок BitTorrent недоступен для этого устройства")
        } catch (e: Exception) {
            failure(e.message)
        }
    }

    private fun failure(reason: String?) = Result.failure(workDataOf("status" to (reason ?: "Ошибка загрузки").take(260)))
}
