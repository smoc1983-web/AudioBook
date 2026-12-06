package com.audiobookdownloader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import kotlinx.coroutines.*

class TorrentActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { Screen() } } }
    }

    @Composable private fun Screen() {
        val scope = rememberCoroutineScope()
        var query by rememberSaveable { mutableStateOf(intent.getStringExtra("query").orEmpty().take(8192)) }
        var unmetered by rememberSaveable { mutableStateOf(true) }
        var books by remember { mutableStateOf(emptyList<RutorBook>()) }
        var jobs by remember { mutableStateOf(emptyList<TorrentJob>()) }
        var message by rememberSaveable { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val wm = remember { WorkManager.getInstance(this) }
        suspend fun refresh() { jobs = withContext(Dispatchers.IO) { TorrentJobs.list(this@TorrentActivity) } }
        fun action(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            message = ""
            scope.launch {
                try { block(); refresh() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (e: LinkageError) { message = "Движок BitTorrent недоступен для этого устройства" }
                catch (e: Exception) { message = e.localizedMessage.orEmpty().ifBlank { "Не удалось выполнить операцию" } }
                finally { busy = false }
            }
        }
        fun add(title: String, magnet: String, number: String, uri: Uri?) = action {
            TorrentJobs.add(this@TorrentActivity,title,magnet,number,uri,unmetered)
            message = "Раздача в списке загрузок"
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) add("","","",uri)
        }
        LaunchedEffect(Unit) { refresh() }
        LazyColumn(Modifier.fillMaxSize().systemBarsPadding().imePadding(),contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            item {
                TextButton(onClick={ finish() }) { Text("Назад") }
                Text("Rutor · BitTorrent",style=MaterialTheme.typography.headlineSmall)
                OutlinedTextField(query,{ query = it.take(8192) },Modifier.fillMaxWidth(),
                    label={ Text("Название книги или magnet-ссылка") },maxLines=3)
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(unmetered,{ unmetered=it },enabled=!busy)
                    Text("Только безлимитное соединение")
                }
                Text("Во время загрузки главы передаются другим участникам со скоростью до 64 КиБ/с. После загрузки раздача останавливается.",
                    style=MaterialTheme.typography.bodySmall)
                Button(enabled=!busy,onClick={
                    if (query.trim().startsWith("magnet:",true)) add("",query.trim(),"",null)
                    else action {
                        books = emptyList()
                        books = RutorCatalog.search(query)
                        message = if (books.isEmpty()) "Аудиокниги в этой выдаче не найдены" else "Найдено раздач: " + books.size
                    }
                }) { Text(if(query.trim().startsWith("magnet:",true)) "Скачать по magnet" else if(query.isBlank()) "Новые аудиокниги на Rutor" else "Найти на Rutor") }
                TextButton(enabled=!busy,onClick={ picker.launch(arrayOf("*/*")) }) { Text("Открыть файл .torrent") }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (message.isNotBlank()) Text(message)
            }
            if (jobs.isNotEmpty()) item { Text("Загрузки",style=MaterialTheme.typography.titleLarge) }
            items(jobs,key={it.workId.toString()}) { job ->
                val flow = remember(job.workId) { wm.getWorkInfoByIdFlow(job.workId) }
                val info by flow.collectAsState(initial=null)
                val state = info?.state
                val edition by produceState("",job.workId,state) {
                    value = info?.outputData?.getString("edition") ?: withContext(Dispatchers.IO) {
                        runCatching { File(TorrentJobs.folder(this@TorrentActivity,job.hash),"edition").readText() }.getOrDefault("")
                    }
                }
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text(job.title,style=MaterialTheme.typography.titleMedium)
                    Text(when(state) {
                        WorkInfo.State.RUNNING -> info?.progress?.getString("status") ?: "Запуск движка"
                        WorkInfo.State.ENQUEUED,WorkInfo.State.BLOCKED -> if(job.unmetered) "В очереди · только безлимитная сеть" else "В очереди"
                        WorkInfo.State.SUCCEEDED -> "В библиотеке"
                        WorkInfo.State.FAILED -> info?.outputData?.getString("status") ?: "Ошибка загрузки"
                        WorkInfo.State.CANCELLED -> "Приостановлено"
                        null -> if(edition.isNotBlank()) "В библиотеке" else "Ожидает запуска"
                    })
                    if (edition.isNotBlank()) TextButton(onClick={
                        startActivity(Intent(this@TorrentActivity,MainActivity::class.java).setAction(AbWidgetRoutes.IMPORTED)
                            .putExtra("edition",edition)); finish()
                    }) { Text("Открыть книгу") }
                    Row {
                        if (state != null && !state.isFinished) TextButton(onClick={ wm.cancelWorkById(job.workId) }) { Text("Пауза") }
                        else if (edition.isBlank()) TextButton(enabled=!busy,onClick={ action { TorrentJobs.resume(this@TorrentActivity,job) } }) { Text("Возобновить") }
                        TextButton(enabled=!busy,onClick={ action { TorrentJobs.remove(this@TorrentActivity,job) } }) { Text("Убрать загрузку") }
                    }
                } }
            }
            items(books,key={it.torrentId}) { book ->
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp)) {
                    Text(book.name,style=MaterialTheme.typography.titleMedium)
                    Text(book.size + " · раздают " + book.seeds)
                    TextButton(enabled=!busy,onClick={ add(book.name,book.magnet,book.torrentId,null) }) { Text("Скачать аудио") }
                } }
            }
        }
    }
}
