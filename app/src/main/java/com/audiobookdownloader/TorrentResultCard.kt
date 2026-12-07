package com.audiobookdownloader

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

internal sealed interface TorrentContents {
    data object Loading : TorrentContents
    data class Ready(val files: List<TorrentEntry>) : TorrentContents
    data class Failed(val message: String) : TorrentContents
}

@Composable
internal fun rememberTorrentContents(book: RutorBook?, attempt: Int,
    load: suspend (RutorBook) -> List<TorrentEntry> = RutorCatalog::files): TorrentContents =
    key(book, attempt) {
        val result by produceState<TorrentContents>(TorrentContents.Loading) {
            if (book != null) value = try {
                TorrentContents.Ready(load(book))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                TorrentContents.Failed(error.localizedMessage ?: "Не удалось получить список файлов")
            } catch (error: LinkageError) {
                TorrentContents.Failed("Движок BitTorrent недоступен на этом устройстве")
            }
        }
        result
    }

@Composable
internal fun TorrentResultCard(book: RutorBook, expanded: Boolean, contents: TorrentContents, theme: AbTheme,
    enabled: Boolean, toggle: () -> Unit, retry: () -> Unit, download: () -> Unit,
    downloadSelection: (String, Set<String>) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().abGlass(theme,18,selected=expanded).padding(12.dp),
        verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().semantics { stateDescription = if(expanded) "Развёрнуто" else "Свёрнуто" }
            .clickable(role=Role.Button, onClickLabel=if(expanded) "Свернуть файлы" else "Показать файлы", onClick=toggle)
            .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
            AbCover(book.name,null,BookRef(book.name,book.page,""),theme,
                Modifier.width(64.dp).height(90.dp),describe=false)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(book.name,color=theme.text,fontWeight=FontWeight.SemiBold)
                Text(book.size + " · раздают " + book.seeds,color=theme.muted,fontSize=13.sp)
            }
            AbIcon(if(expanded) AbIcon.UP else AbIcon.DOWN,theme.accent)
        }
        if (expanded) when (contents) {
            TorrentContents.Loading -> Text("Получение списка файлов…",color=theme.muted)
            is TorrentContents.Failed -> {
                Text(contents.message,color=theme.text)
                AbButton("Повторить просмотр",theme,onClick=retry)
            }
            is TorrentContents.Ready -> {
                Text("Файлов в раздаче: " + contents.files.size,color=theme.text,fontWeight=FontWeight.SemiBold)
                TorrentFolderBrowser(contents.files,theme,enabled,downloadSelection)
            }
        }
        AbButton("Скачать аудио",theme,enabled=enabled,onClick=download)
    }
}


// Browse one folder at a time; selection always uses the exact validated paths in the metadata.
@Composable
internal fun TorrentFolderBrowser(files: List<TorrentEntry>, theme: AbTheme, enabled: Boolean,
    download: (String, Set<String>) -> Unit) {
    val context = LocalContext.current
    var folder by remember(files) { mutableStateOf("") }
    val prefix = if(folder.isEmpty()) "" else folder + "/"
    val children = remember(files,folder) { files.filter { it.path.startsWith(prefix) } }
    val groups = remember(children,prefix) {
        children.filter { '/' in it.path.removePrefix(prefix) }
            .groupBy { it.path.removePrefix(prefix).substringBefore('/') }.toSortedMap()
    }
    val direct = remember(children,prefix) { children.filter { '/' !in it.path.removePrefix(prefix) } }
    fun paths(entries: List<TorrentEntry>) = entries.filter { it.audio }.map { it.path }.toSet()
    if(folder.isNotEmpty()) {
        AbButton("На папку выше",theme) { folder = folder.substringBeforeLast('/',"") }
        Text(folder,color=theme.muted,fontSize=12.sp)
        val selection = paths(children)
        if(selection.size>TorrentEngine.maxAudioFiles)Text("Выберите вложенную папку: больше 5000 аудиофайлов",color=theme.muted)
        AbButton("Скачать папку",theme,enabled=enabled && selection.size in 1..TorrentEngine.maxAudioFiles) {
            download(folder.substringAfterLast('/'),selection)
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max=360.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
        items(groups.entries.toList(),key={ "d:" + it.key }) { (name,entries) ->
            Column(Modifier.fillMaxWidth().abGlass(theme,12).padding(8.dp)) {
                Row(Modifier.fillMaxWidth().clickable(role=Role.Button) { folder = prefix + name }.heightIn(min=44.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text("Папка: " + name,color=theme.text,modifier=Modifier.weight(1f))
                    Text(Formatter.formatFileSize(context,entries.sumOf { it.bytes }),color=theme.muted,fontSize=12.sp)
                }
                val selection = paths(entries)
                AbButton("Скачать папку: " + name,theme,enabled=enabled && selection.size in 1..TorrentEngine.maxAudioFiles) {
                    download(name,selection)
                }
            }
        }
        items(direct,key={ "f:" + it.path }) { file ->
            Column(Modifier.fillMaxWidth().padding(4.dp)) {
                val name = file.path.substringAfterLast('/')
                Text(name + " · " + Formatter.formatFileSize(context,file.bytes),color=theme.text,fontSize=14.sp)
                if(file.audio) AbButton("Скачать файл: " + name,theme,enabled=enabled) {
                    download(name.substringBeforeLast('.'),setOf(file.path))
                } else Text("Не аудиофайл",color=theme.muted,fontSize=12.sp)
            }
        }
    }
}
