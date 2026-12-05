package com.audiobookdownloader

import android.content.SharedPreferences
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp

internal fun libraryStatusMatches(status:Int,prefs:SharedPreferences,ref:BookRef,local:LibraryBook?,playback:ServicePlaybackState) =
    when(status) {
        1 -> local?.files?.isNotEmpty()==true
        2 -> local?.files.isNullOrEmpty()
        3 -> AbListeningFeatures.started(prefs,ref,local,playback)
        4 -> AbListeningFeatures.completed(prefs,ref,local)
        else -> true
    }

/** Only reorder the slots belonging to a cycle whose authority supplied a volume number. */
internal fun confirmedVolumeOrder(prefs:SharedPreferences,books:List<BookRef>):List<BookRef> {
    val slots=books.mapIndexedNotNull { index,ref ->
        val display=BookMetadata.ref(prefs,ref,null)
        val evidence=SeriesAuthorityCache.evidence(prefs,ref.title,display.author)
        evidence?.order?.let{Triple(index,evidence.seriesUrl,it)}
    }
    val result=books.toMutableList()
    for(group in slots.groupBy{it.second}.values) {
        val sorted=group.sortedBy{it.third}
        group.forEachIndexed{i,slot->result[slot.first]=books[sorted[i].first]}
    }
    return result
}

@Composable
internal fun AbLibraryBatch(refs:List<BookRef>,books:List<LibraryBook>,data:AbScreenData,actions:AbActions,theme:AbTheme) {
    var downloads by remember { mutableStateOf(emptyList<BookRef>()) }
    AbLibraryBatchSelection(refs,books,theme,{downloads=it},actions.deleteBook)
    if(downloads.isNotEmpty())AbCollectionDownloads(downloads,data.downloadedIndex,data.downloads,theme,
        actions.downloadEdition,{downloads=emptyList()},onBatch=actions.downloadBatch)
}

@Composable
internal fun AbLibraryBatchSelection(refs:List<BookRef>,books:List<LibraryBook>,theme:AbTheme,
    download:(List<BookRef>)->Unit,delete:(LibraryBook,(Boolean,String)->Unit)->Unit) {
    var candidates by remember { mutableStateOf(emptyList<BookRef>()) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var confirm by remember { mutableStateOf(emptyList<LibraryBook>()) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    AbButton("Выбрать книги",theme) {
        candidates=refs.distinctBy(::bookRefIdentity)
        selected=emptySet()
        error=""
    }
    if(confirm.isNotEmpty()) {
        val next=confirm.first()
        LaunchedEffect(running,next.bookId,next.folder) {
            if(running)delete(next){ok,message->
                if(ok)confirm=confirm.drop(1) else {running=false;error=message}
                if(confirm.isEmpty())running=false
            }
        }
        AbDialog("Удалить скачанные главы?",theme,{if(!running)confirm=emptyList()}) {
            Text(confirm.joinToString("\n"){it.title},color=theme.text)
            Text("Коллекции, позиции и закладки сохранятся.",color=theme.muted)
            if(error.isNotBlank())Text(error,color=theme.error)
            AbButton(if(running)"Удаляем…" else "Подтвердить удаление",theme,enabled=!running){error="";running=true}
            AbButton("Отмена",theme,enabled=!running){confirm=emptyList()}
        }
    } else if(candidates.isNotEmpty()) {
        var page by remember(candidates){mutableIntStateOf(0)}
        val chosen=candidates.filter{bookRefIdentity(it) in selected}
        val targets=chosen.mapNotNull{abFindLocal(books,it.title,it.editionId)}.distinctBy{it.bookId}
        AbDialog("Выбрать книги",theme,{candidates=emptyList()}) {
            if(candidates.size>12) {
                AbButton("Предыдущие книги",theme,enabled=page>0){page--}
                AbButton("Следующие книги",theme,enabled=(page+1)*12<candidates.size){page++}
            }
            candidates.drop(page*12).take(12).forEach { ref ->
                val id=bookRefIdentity(ref)
                Row(Modifier.toggleable(id in selected,role=Role.Checkbox){checked->
                    selected=if(checked)selected+id else selected-id
                },verticalAlignment=Alignment.CenterVertically) {
                    Checkbox(id in selected,null)
                    val local=abFindLocal(books,ref.title,ref.editionId)
                    val display=abBookDisplay(ref,local)
                    Text(listOf(display.title,display.narrator.ifBlank{ref.url}).filter{it.isNotBlank()}.joinToString(" · "),color=theme.text,fontSize=14.sp)
                }
            }
            AbButton("Скачать выбранные · "+chosen.size,theme,enabled=chosen.isNotEmpty()){
                candidates=emptyList();download(chosen)
            }
            AbButton("Удалить файлы · "+targets.size,theme,enabled=targets.isNotEmpty() && targets.none{it.identityAmbiguous}){
                confirm=targets;candidates=emptyList()
            }
        }
    }
}
