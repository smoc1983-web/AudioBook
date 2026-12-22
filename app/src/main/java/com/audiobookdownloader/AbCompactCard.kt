package com.audiobookdownloader

import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

internal fun cardIntent(title:String, author:String, page:String):Intent =
    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,bookCardText(title,author,page))

@Composable
internal fun AbCompactCard(ref:BookRef, local:LibraryBook?, data:AbScreenData, books:List<LibraryBook>,
    prefs:SharedPreferences, theme:AbTheme, actions:AbActions, online:PlayerData?=null,
    dismiss:()->Unit={}, more:@Composable ()->Unit) = key(ref,local?.bookId) {
    val context=LocalContext.current
    val display=BookMetadata.ref(prefs,ref,local)
    val author=display.author.ifBlank { prefs.getString(abAuthorKey(ref.title),"").orEmpty() }
    val page=ref.url.takeUnless { local?.identityAmbiguous==true ||
        (local!=null && local.editionId.isNotBlank() && local.editionId!=ref.editionId) }.orEmpty()
    val eligible=supportedBookUrl(page)!=null || OpenAudioCatalog.fromPage(page)!=null
    var download by remember { mutableStateOf(false) }
    var trip by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var limit by remember { mutableIntStateOf(3) }
    var loaded by remember { mutableStateOf<AbDownloadEdition?>(null) }
    var error by remember { mutableStateOf("") }
    if(online==null && eligible && (local==null || download) && loaded==null && error.isEmpty()) {
        AbReadDownloadEdition(ref) { value,message ->
            if(value!=null && (value.sourceTitle.isBlank() ||
                abOpenedBookMatches(BookLink(ref.title,page,ref.cover,author),value.sourceTitle,value.sourceAuthor))) loaded=value
            else error=message.ifBlank { "Не удалось подтвердить издание" }
        }
    }
    val edition=remember(online,loaded,ref) {
        if(online==null) loaded else AbDownloadEdition(ref,online.tracks,
            EditionDownloadRules.isPreviewPlaylist(ref.title,online.tracks.map{it.src},online.tracks.map{it.title})
                || AbSourceAvailability.get(prefs,ref.url)==AbChapterAvailability.PREVIEW)
    }
    val network=remember(edition) { edition?.tracks.orEmpty().map {
        ServiceTrack(it.title,it.src,it.duration*1000,ref.editionId)
    } }
    val tracks=remember(local,network) {
        if(local!=null) StableProgress.localTracks(prefs,local.title,local.files,local.editionId,local.bookId) else network
    }
    val resume=remember(tracks,data.version) { if(tracks.isEmpty())null else StableProgress.resume(prefs,ref.title,tracks) }
    val savedEdition=local ?: ref.editionId.takeIf { it.isNotBlank() }?.let { abFindLocal(books,ref.title,it) }
    val complete=remember(savedEdition,data.version) {
        abDeviceStatus(prefs,savedEdition).state==AbDeviceState.COMPLETE
    }
    val canDownload=!complete && (eligible || online!=null) && edition?.preview!=true &&
        (edition==null || edition.tracks.any { !EditionDownloadRules.isSegmented(it.src) && !isTrackDownloaded(it,ref.title,data.downloadedIndex) })
    val metadata=remember(ref,data.version){ abStoredCatalog(prefs,ref.title) }
    val series=display.seriesLabel.ifBlank { metadata.cycles.firstOrNull()?.title.orEmpty() }
    AbCardHeader(ref,local,theme,display,author,page,series,tracks.size,canDownload,
        resume!=null && (resume.index>0 || resume.position>0),tracks.isNotEmpty() || page.isNotBlank(),
        play={
            dismiss()
            if(online!=null) actions.playOnline(resume?.index ?: 0) else actions.openRef(ref)
        },onDownload={download=!download})
    if(error.isNotEmpty())AbButton("$error · Повторить",theme){error=""}
    if(download && canDownload && edition!=null) {
        AbEditionDownloadControls(edition,data.downloadedIndex,data.downloads.filter {
            it.state==TrackState.DOWNLOADING && it.book==ref.title
        }.map{it.track.title}.toSet(),theme,actions.downloadEdition)
        if(network.any { isNetworkAudio(it.src) && !EditionDownloadRules.isSegmented(it.src) }) {
            AbButton("В дорогу",theme){trip=!trip}
            if(trip) {
                val saved=StableProgress.resume(prefs,ref.title,network)
                val playing=data.playback
                val state=if(playing.bookTitle==ref.title && playing.sourceType=="online" && playing.tracks==network)playing
                    else ServicePlaybackState(ref.title,"online",network,saved.index,saved.position,speed=AbBookProgress.savedSpeed(prefs,ref.title))
                AbTripPanel(data.copy(playback=state),books,ref,theme,actions.downloadTrip){trip=false}
            }
        }
    }
    if(eligible && edition==null && (download || local==null) && error.isBlank())Text("Загружаем главы…",color=theme.muted)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        AbButton("Главы",theme,Modifier.weight(1f),primary=!description){description=false}
        AbButton("Описание",theme,Modifier.weight(1f),primary=description){description=true}
    }
    if(description) {
        var attempt by remember { mutableIntStateOf(0) }
        var body by remember { mutableStateOf("Загружаем описание…") }
        LaunchedEffect(attempt) {
            body=try { BookDescriptionRepository(context.applicationContext).load(ref,local,attempt>0).text }
            catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){"Описание недоступно"}
        }
        Text(body,color=theme.text,fontSize=15.sp,lineHeight=22.sp)
        AbButton("Обновить описание",theme){attempt++}
    } else {
        tracks.take(limit).forEachIndexed { index,track ->
            if(online!=null) AbOnlineChapter(data,actions,theme,index,online.tracks[index],complete)
            else Row(Modifier.fillMaxWidth().clickable {
                dismiss()
                actions.playCardChapter(ref,local,tracks,index)
            }.padding(vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("▶  ",color=theme.accent)
                Text(track.title,color=theme.text,modifier=Modifier.weight(1f),fontSize=14.sp)
                if(track.durationMs>0) Text(formatMillis(track.durationMs),color=theme.muted,fontSize=12.sp)
            }
        }
        if(limit<tracks.size)AbButton(if(limit==3)"Все главы" else "Ещё главы",theme){limit+=40}
    }
    AbButton(if(expanded)"Скрыть сведения" else "Издание и озвучка",theme){expanded=!expanded}
    if(expanded) {
        Text(display.title,color=theme.text)
        if(display.narrator.isNotBlank())Text(display.narrator,color=theme.muted)
        if(page.isNotBlank())Text(bookSiteName(page),color=theme.muted)
        if(metadata.genres.isNotEmpty())Text(metadata.genres.joinToString(" · "),color=theme.muted)
        if(metadata.genreOrigin.isNotBlank())Text("Источник жанра: "+metadata.genreOrigin,color=theme.muted)
        more()
    }
}

@Composable
internal fun AbCardHeader(ref:BookRef,local:LibraryBook?,theme:AbTheme,display:BookDisplay,author:String,
    page:String,series:String,count:Int,canDownload:Boolean,continuing:Boolean,enabled:Boolean,
    play:()->Unit,onDownload:()->Unit) {
    val context=LocalContext.current
    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        AbCover(ref.title,local,ref,theme,Modifier.width(80.dp).height(110.dp),describe=false,strictEdition=local==null)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
            Text(display.title,color=theme.text,fontWeight=FontWeight.Bold,fontSize=20.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            if(author.isNotBlank())Text(author,color=theme.text,fontSize=15.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            if(series.isNotBlank())Text(series,color=theme.muted,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(listOfNotNull(if(local!=null)"На устройстве" else "Онлайн",count.takeIf{it>0}?.let{"Глав: $it"}).joinToString(" · "),color=theme.accent,fontSize=13.sp)
        }
    }
    Text("Поделиться карточкой",color=theme.accent,fontWeight=FontWeight.SemiBold,fontSize=14.sp,
        modifier=Modifier.fillMaxWidth().clickable(role=androidx.compose.ui.semantics.Role.Button) {
            try { context.startActivity(Intent.createChooser(cardIntent(display.title,author,page),"Поделиться книгой")) }
            catch(_:android.content.ActivityNotFoundException){ Toast.makeText(context,"Нет приложений для отправки",Toast.LENGTH_SHORT).show() }
        }.padding(vertical=10.dp))
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        AbButton(if(continuing)"Продолжить" else "Слушать",
            theme,Modifier.weight(1f),primary=true,enabled=enabled) {
            play()
        }
        if(canDownload)AbButton("Скачать",theme,Modifier.weight(1f)){onDownload()}
    }
}
