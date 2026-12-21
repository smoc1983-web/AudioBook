package com.audiobookdownloader

import androidx.compose.foundation.layout.size
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.io.File

data class BookLink(
    val title: String,
    val url: String,
    val coverUrl: String = "",
    val author: String = "",
    val sources: List<BookSource> = emptyList(),
    val genres: List<String> = emptyList(),
    val cycles: List<BookCycle> = emptyList(),
    val genreOrigin: String = "",
    val searchQuery: String = "",
    val narrator: String = "",
    val catalogState: String = ""
)

data class AudioTrack(
    val title: String,
    val duration: Int,
    val src: String
)

data class PlayerData(
    val bookId: String,
    val duration: Int,
    val tracks: List<AudioTrack>
)

data class LibraryBook(
    val title: String,
    val folder: File,
    val files: List<File>,
    val folderUri: String = "",
    val coverUri: String = "",
    val coverFilePath: String = "",
    val coverRevision: Long = 0L,
    val audioSizes: Map<String,Long> = emptyMap(),
    val editionId:String="",
    val chapterSources:Map<String,String> = emptyMap(),
    val identityAmbiguous:Boolean=false,
    val identityOrigin:String=""
) {
    val bookId:String by lazy(LazyThreadSafetyMode.PUBLICATION){if(editionId.isNotBlank())LibraryRecordRules.bookId(editionId) else "l3-"+ChapterIdentity.hash(identityOrigin.ifBlank{folderUri}.ifBlank{folder.absolutePath})}
    val audioBytes:Long get()=audioSizes.values.sum()
    val sizeKnown:Boolean get()=files.isNotEmpty() && audioSizes.size==files.size
}

enum class TrackState {
    READY,
    DOWNLOADING,
    DOWNLOADED,
    ERROR
}

enum class AppPage {
    SEARCH,
    LIBRARY,
    COLLECTIONS,
    PLAYER
}

// The selected source belongs to this request; failures never replace it with another site.
internal data class AbBookOpen(val book:BookLink,val sourceUrl:String,val direct:Boolean=false)
internal fun abEditionProblem(open:AbBookOpen, page:String, title:String, author:String,
                             narrator:String="", preview:Boolean=false):String? {
    val book=open.book
    val work=if(preview)title.removeSuffix(" (ознакомительный фрагмент)") else title
    if(work.isBlank())return "Источник не сообщил название книги. Откройте страницу на сайте."
    val original=runCatching { java.net.URI(open.sourceUrl) }.getOrNull()
    val destination=runCatching { java.net.URI(page) }.getOrNull()
    val moved=original==null||destination==null||
        original.rawPath.orEmpty().trimEnd('/')!=destination.rawPath.orEmpty().trimEnd('/')||
        original.rawQuery!=destination.rawQuery
    if(open.direct){
        if(!moved)return null
        return "Адрес книги изменился. Откройте новую страницу на сайте и проверьте издание."
    }
    // Older Akniga sidebar cards concatenated caption, performer and comment count.
    // Reconstruct that exact label from this page, never trim a bare volume number.
    val legacyCaption=!moved&&original?.host=="akniga.org"&&book.author.isBlank()&&
        author.isNotBlank()&&narrator.isNotBlank()&&book.cycles.isEmpty()&&
        book.title.substringBeforeLast(' ')=="$author – $work $narrator"&&
        book.title.substringAfterLast(' ').toUIntOrNull()!=null
    // Search headings may include an author that the same site's home card omits.
    val heading=if(!moved&&author.isNotBlank()&&book.author.isBlank()&&
        listOf(" – "," — "," - ").any{book.title.startsWith(author+it,ignoreCase=true)})
        book.copy(title=book.title.substring(author.length+3),author=author)
    else book
    if(!legacyCaption&&!abOpenedBookMatches(book,work,author)&&
        (heading===book||!abOpenedBookMatches(heading,work,author)))
        return "Название, том или автор на странице не совпадают с карточкой. Обновите результаты или выберите другое издание."
    val expected=SearchEditionIdentity.voiceKey(book.title,book.narrator)
    val actual=SearchEditionIdentity.voiceKey(work,narrator)
    if(expected.isNotEmpty()&&actual.isNotEmpty()&&!SearchEditionIdentity.sameVoice(expected,actual))
        return "На странице указан другой чтец. Выберите нужную озвучку."
    if(moved&&(book.author.isBlank()||author.isBlank()||expected.isBlank()||actual.isBlank()))
        return "Адрес изменился, подтвердить автора и озвучку не удалось. Проверьте издание на сайте."
    return null
}

internal fun abOpenedBookMatches(book:BookLink,title:String,author:String):Boolean {
    if(book.cycles.isEmpty())return OpenedBookIdentity.matches(book.title,title,book.author,author,"",null)
    // Require a known cycle/volume; do not strip arbitrary words or numbers from titles.
    return book.cycles.any{cycle->OpenedBookIdentity.matches(book.title,title,book.author,author,cycle.title,cycle.order)}
}


internal data class AbGenreReturn(
    val name:String,val query:String,val pages:Map<String,AbGenrePage>,val next:Map<String,AbGenrePage>,
    val reports:Map<String,SiteSearchResult>,val visited:Map<String,Set<String>>,
    val externalBatch:Int,val externalMore:Boolean,val externalBooks:List<BookLink>,
    val externalVisited:Set<String>,val externalStatus:String,
    val visibleCount:Int,val pending:Set<String>,val native:AbNativeGenre?=null
)
internal data class AbSearchVisit(val url:String,val narratorScroll:Int=0,val sourceScroll:Int=0)

internal data class AbSearchReturn(
    val screenId:Int,val query:String,val books:List<BookLink>,val status:String,
    val cycle:BookCycle?,val cycleBrowsing:Boolean,val genre:AbGenreReturn,
    val scrollIndex:Int,val scrollOffset:Int,val interrupted:Boolean,val source:String="",val selectedKey:String="",val selectedUrl:String="",val scrollKey:String=""
)

data class BookSource(val site: String, val url: String, val coverUrl: String = "")
data class BookCycle(val title: String, val url: String = "", val order: Double? = null,
    val referenceUrl:String="",val referenceSite:String="",val parentTitle:String="",
    val seedTitle:String="",val seedAuthor:String="")
data class SiteSearchResult(val books: List<BookLink>, val error: String = "",
    val pagesVisited:Int=0, val morePages:Boolean=false, val fromCache:Boolean=false, val durationMs:Long=0,
    val queueMs:Long=0, val parseMs:Long?=null)
