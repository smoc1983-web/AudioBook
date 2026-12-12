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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.io.File
import kotlinx.coroutines.*

class TorrentActivity: ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HolidayAppearance.applyOnce(this)
        setContent {
            val prefs = remember { getSharedPreferences("audiobook_downloader",0) }
            val theme = remember { abAppearanceTheme(prefs) }
            val density = LocalDensity.current
            val scale = prefs.getFloat("appearance_text_scale",1f).coerceIn(.85f,1.5f)
            SideEffect {
                val bars = androidx.core.view.WindowCompat.getInsetsController(window,window.decorView)
                bars.isAppearanceLightStatusBars = theme.light
                bars.isAppearanceLightNavigationBars = theme.light
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density,density.fontScale*scale),
                LocalContentColor provides theme.text) {
                Box(Modifier.fillMaxSize()) {
                    AbThemeBackdrop(theme,prefs.getString("custom_background_uri",null),Modifier.fillMaxSize())
                    Screen(theme)
                }
            }
        }
    }

    @Composable private fun Screen(theme: AbTheme) {
        val scope = rememberCoroutineScope()
        var query by rememberSaveable { mutableStateOf(intent.getStringExtra("query").orEmpty().take(8192)) }
        val historyPrefs=remember{getSharedPreferences("torrent_search_history",0)}
        var history by remember{mutableStateOf(AbQueryHistory.read(historyPrefs))}
        var historyOpen by rememberSaveable{mutableStateOf(false)}
        var unmetered by rememberSaveable { mutableStateOf(true) }
        var books by remember { mutableStateOf(emptyList<RutorBook>()) }
        var expanded by remember { mutableStateOf<RutorBook?>(null) }
        var attempt by remember { mutableIntStateOf(0) }
        val metadataCache = remember(books) { RutorMetadataCache() }
        val contents = rememberTorrentContents(expanded,attempt,metadataCache::files)
        var jobs by remember { mutableStateOf(emptyList<TorrentJob>()) }
        var message by rememberSaveable { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var selectionJob by remember { mutableStateOf<TorrentJob?>(null) }
        var selectionFiles by remember { mutableStateOf(emptyList<TorrentEntry>()) }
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
        fun add(title: String, magnet: String, number: String, uri: Uri?, selected: Set<String>? = null, metadata: ByteArray? = null) = action {
            TorrentJobs.add(this@TorrentActivity,title,magnet,number,uri,unmetered,selected,metadata)
            message = "Раздача в списке загрузок"
        }
        if(selectionJob!=null) AbDialog("Выберите отдельную книгу",theme,{selectionJob=null}) {
            val job=selectionJob!!
            TorrentFolderBrowser(selectionFiles,theme,!busy) { title,paths ->
                selectionJob=null
                action {
                    val bytes=withContext(Dispatchers.IO) {
                        File(TorrentJobs.folder(this@TorrentActivity,job.key),"book.torrent").inputStream().let(TorrentEngine::readMetadata)
                    }
                    TorrentJobs.add(this@TorrentActivity,title,"magnet:?xt=urn:btih:"+job.hash,job.number,null,job.unmetered,paths,bytes)
                    message="Выбранная книга в списке загрузок"
                }
            }
        }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) add("","","",uri)
        }
        var exportEdition by rememberSaveable { mutableStateOf("") }
        val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            val selectedEdition = exportEdition
            exportEdition = ""
            if(uri != null && selectedEdition.isNotBlank()) action {
                val location = TorrentFileExport.copy(this@TorrentActivity,selectedEdition,uri)
                message = "Копия сохранена: " + location
            }
        }
        LaunchedEffect(Unit) { refresh() }
        LazyColumn(Modifier.fillMaxSize().systemBarsPadding().imePadding(),contentPadding=PaddingValues(16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            item {
                Column(Modifier.fillMaxWidth().abGlass(theme,18).padding(14.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment=Alignment.CenterVertically) {
                        AbIconButton(AbIcon.BACK,"Назад",theme,onClick={ finish() })
                        Text("Rutor · BitTorrent",color=theme.text,fontWeight=FontWeight.Bold,fontSize=22.sp)
                    }
                    Text("Внимание: скачивание с Rutor работает только через VPN.",
                        color=theme.text,fontWeight=FontWeight.SemiBold,fontSize=14.sp)
                    AbTextField(query,"Название книги или magnet-ссылка",theme,{query=it.take(8192);historyOpen=true})
                    if(history.isNotEmpty()) {
                        AbButton(if(historyOpen)"Скрыть историю поиска" else "История поиска",theme){historyOpen=!historyOpen}
                        if(historyOpen) {
                            val suggestions=AbQueryHistory.suggestions(history,query).ifEmpty{history.take(6)}
                            suggestions.forEach { previous ->
                                AbButton(previous,theme,enabled=!busy){query=previous;historyOpen=false}
                            }
                            AbButton("Очистить историю",theme,enabled=!busy){AbQueryHistory.clear(historyPrefs);history=emptyList();historyOpen=false}
                        }
                    }
                    Row(Modifier.fillMaxWidth().toggleable(value=unmetered,enabled=!busy,role=Role.Checkbox,
                        onValueChange={ unmetered=it }),verticalAlignment=Alignment.CenterVertically) {
                        Checkbox(unmetered,null,colors=CheckboxDefaults.colors(checkedColor=theme.accent,
                            uncheckedColor=theme.muted,checkmarkColor=theme.background))
                        Text("Только безлимитное соединение",color=theme.text,modifier=Modifier.padding(start=8.dp))
                    }
                    Text("Место сохранения: Библиотека → скачанные книги. Файлы во внутреннем хранилище; готовую книгу можно скопировать в папку телефона.",
                        color=theme.muted,fontSize=13.sp)
                    Text("Во время загрузки главы передаются другим участникам со скоростью до 64 КиБ/с. После загрузки раздача останавливается.",
                        color=theme.muted,fontSize=13.sp)
                    val label = if(query.trim().startsWith("magnet:",true)) "Скачать по magnet" else if(query.isBlank()) "Новые аудиокниги на Rutor" else "Найти на Rutor"
                    AbButton(label,theme,primary=true,enabled=!busy) {
                        if (query.trim().startsWith("magnet:",true)) add("",query.trim(),"",null)
                        else action {
                            if(query.isNotBlank()) { AbQueryHistory.add(historyPrefs,query);history=AbQueryHistory.read(historyPrefs) }
                            historyOpen=false
                            expanded = null
                            books = emptyList()
                            books = RutorCatalog.search(query)
                            message = if (books.isEmpty()) "Аудиокниги в этой выдаче не найдены" else "Найдено раздач: " + books.size
                        }
                    }
                    AbButton("Открыть файл .torrent",theme,enabled=!busy) { picker.launch(arrayOf("*/*")) }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(),color=theme.accent)
                    if (message.isNotBlank()) Text(message,color=theme.text)
                }
            }
            if (jobs.isNotEmpty()) item { Text("Загрузки",style=MaterialTheme.typography.titleLarge) }
            items(jobs,key={it.workId.toString()}) { job ->
                val flow = remember(job.workId) { wm.getWorkInfoByIdFlow(job.workId) }
                val info by flow.collectAsState(initial=null)
                val state = info?.state
                val editions by produceState(emptyList<TorrentJobs.Edition>(),job.workId,state,info?.progress) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { TorrentJobs.editions(TorrentJobs.folder(this@TorrentActivity,job.key)) }.getOrDefault(emptyList())
                    }
                }
                val failedLimit=state==WorkInfo.State.FAILED && info?.outputData?.getString("status").orEmpty().let {
                    it.contains("5000 аудиофайлов") || it.contains("256 папок")
                }
                Column(Modifier.fillMaxWidth().abGlass(theme,18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                    Text(job.title,style=MaterialTheme.typography.titleMedium)
                    Text(when(state) {
                        WorkInfo.State.RUNNING -> info?.progress?.getString("status") ?: "Запуск движка"
                        WorkInfo.State.ENQUEUED,WorkInfo.State.BLOCKED -> if(job.unmetered) "В очереди · только безлимитная сеть" else "В очереди"
                        WorkInfo.State.SUCCEEDED -> "Скачано · Библиотека (внутреннее хранилище)"
                        WorkInfo.State.FAILED -> info?.outputData?.getString("status") ?: "Ошибка загрузки"
                        WorkInfo.State.CANCELLED -> "Приостановлено"
                        null -> if(editions.isNotEmpty()) "В библиотеке" else "Ожидает запуска"
                    })
                    editions.forEach { edition ->
                        if(editions.size>1) Text(edition.title,color=theme.text,fontWeight=FontWeight.SemiBold)
                        AbButton("Открыть книгу",theme) {
                            startActivity(Intent(this@TorrentActivity,MainActivity::class.java).setAction(AbWidgetRoutes.IMPORTED)
                                .putExtra("edition",edition.id)); finish()
                        }
                        AbButton("Сохранить в папку телефона",theme,enabled=!busy) {
                            exportEdition = edition.id
                            exportPicker.launch(null)
                        }
                    }
                    if (state != null && !state.isFinished) AbButton("Пауза",theme) { wm.cancelWorkById(job.workId) }
                    else if(failedLimit) AbButton("Выбрать отдельную книгу",theme,enabled=!busy) {
                        action {
                            selectionFiles=withContext(Dispatchers.IO) {
                                val bytes=File(TorrentJobs.folder(this@TorrentActivity,job.key),"book.torrent").inputStream().let(TorrentEngine::readMetadata)
                                RutorCatalog.filesFromMetadata("magnet:?xt=urn:btih:"+job.hash,bytes)
                            }
                            selectionJob=job
                        }
                    }
                    else if (state!=WorkInfo.State.SUCCEEDED && (editions.isEmpty()||state==WorkInfo.State.FAILED||state==WorkInfo.State.CANCELLED))
                        AbButton("Возобновить",theme,enabled=!busy) { action { TorrentJobs.resume(this@TorrentActivity,job) } }
                    AbButton("Убрать загрузку",theme,enabled=!busy) { action { TorrentJobs.remove(this@TorrentActivity,job) } }
                }
            }
            items(books,key={it.torrentId}) { book ->
                TorrentResultCard(book,expanded==book,contents,theme,!busy,
                    toggle={ expanded=if(expanded==book) null else book },
                    retry={ attempt++ },download={ add(book.name,book.magnet,book.torrentId,null,metadata=metadataCache.verifiedBytes(book.magnet)) },
                    downloadSelection={ title, paths -> add(title,book.magnet,book.torrentId,null,paths,metadataCache.verifiedBytes(book.magnet)) })
            }
        }
    }
}
