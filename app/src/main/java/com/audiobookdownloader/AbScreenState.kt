package com.audiobookdownloader

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** Ephemeral screen state; persistent/saveable values retain their existing stores. */
@androidx.compose.runtime.Stable
internal class AbAppUiState(private val prefs: android.content.SharedPreferences) {
    var appSkin by mutableStateOf( abReadGlassSkin(prefs) )
    var customBackgroundUri by mutableStateOf( prefs.getString( "custom_background_uri", null ) )
    var currentUrl by mutableStateOf("")
    var unifiedSources by mutableStateOf(AbBookSources.searchOrder)
    var unifiedQuery by mutableStateOf("")
    var unifiedSearchId by mutableStateOf(0)
    var searchRetry by mutableStateOf<AbSearchRetry?>(null)
    var retryAnswered by mutableStateOf<Set<String>>(emptySet())
    var searchReports by mutableStateOf<Map<String, SiteSearchResult>>(emptyMap())
    var attemptedAudioSources=emptySet<String>()
    var rankedSearch by mutableStateOf<BookRankingRules.Book?>(null)
    var narrationSearch by mutableStateOf<NarrationLookup?>(null)
    var detectedCycle by mutableStateOf<BookCycle?>(null)
    var selectedCycle by mutableStateOf<BookCycle?>(null)
    var cycleBrowsing by mutableStateOf(false)
    var cycleLoading by mutableStateOf(false)
    var cycleRequestId by mutableStateOf(0)
    var searchSessionActive by mutableStateOf(false)
    var searchScreenId by mutableStateOf(0)
    var searchReturns by mutableStateOf<List<AbSearchReturn>>(emptyList())
    var searchScrollTarget by mutableStateOf(0 to 0)
    var searchRestoreKey by mutableStateOf("")
    var searchSelectedKey by mutableStateOf("")
    var searchSelectedUrl by mutableStateOf("")
    var searchRestored by mutableStateOf(false)
    var searchVisits by mutableStateOf<Map<String,AbSearchVisit>>(emptyMap())
    var searchOpenedUrls by mutableStateOf<Set<String>>(emptySet())
    var selectedGenre by mutableStateOf("")
    var selectedNativeGenre by mutableStateOf<AbNativeGenre?>(null)
    var genreQuery by mutableStateOf("")
    var genreResultTarget by mutableStateOf(AB_GENRE_PAGE)
    var genreDeferredPending by mutableStateOf(emptySet<String>())
    var genreRequestId by mutableStateOf(0)
    var genrePending by mutableStateOf<Set<String>>(emptySet())
    var genrePages by mutableStateOf<Map<String,AbGenrePage>>(emptyMap())
    var genreNext by mutableStateOf<Map<String,AbGenrePage>>(emptyMap())
    var genreReports by mutableStateOf<Map<String,SiteSearchResult>>(emptyMap())
    var genreVisited by mutableStateOf<Map<String,Set<String>>>(emptyMap())
    var genreExternalId by mutableStateOf(0)
    var genreExternalBatch by mutableStateOf(0)
    var genreExternalLoading by mutableStateOf(false)
    var genreExternalMore by mutableStateOf(false)
    var genreExternalBooks by mutableStateOf(emptyList<BookLink>())
    var genreExternalVisited by mutableStateOf(emptySet<String>())
    var genreExternalStatus by mutableStateOf("")
    var genreMergeJob by mutableStateOf<kotlinx.coroutines.Job?>(null)
    var genreMergeVersion by mutableStateOf(0)
    var genreMerging by mutableStateOf(false)
    var unifiedMergeJob by mutableStateOf<kotlinx.coroutines.Job?>(null)
    var unifiedMergeVersion by mutableStateOf(0)
    var unifiedMerging by mutableStateOf(false)
    var loadId by mutableStateOf(0)
    var status by mutableStateOf("Вставьте ссылку")
    var pageTitle by mutableStateOf("")
    var bookLinks by mutableStateOf<List<BookLink>>(emptyList())
    var player by mutableStateOf<PlayerData?>(null)
    var insideBook by mutableStateOf(false)
    var bookOpening by mutableStateOf<AbBookOpen?>(null)
    var bookPageLoading by mutableStateOf(false)
    var bookPageError by mutableStateOf("")
    var bookOpenId by mutableStateOf(0)
    var resumeAfterLoad by mutableStateOf(false)
    var currentBookAuthor by mutableStateOf("")
    var currentCoverUrl by mutableStateOf("")
    var coverRefresh by mutableStateOf(0)
    var userDataVersion by mutableStateOf(0)
    var coverRetentionVersion by mutableStateOf(0)
    // Keep the active search request alive while a separate book page owns bookLinks/status.
    var searchBehindBook by mutableStateOf(false)
        private set
    fun preserveSearchForBook():Boolean {
        if(searchBehindBook)return true
        if(insideBook||searchReturns.lastOrNull()?.screenId!=searchScreenId||selectedGenre.isNotBlank()||
            (unifiedQuery.isBlank()&&!cycleLoading&&!unifiedMerging))return false
        searchBehindBook=true
        return true
    }
    fun leaveBookSearch():Boolean {
        val continued=searchBehindBook
        searchBehindBook=false
        return continued
    }
    fun activeSearchBooks():List<BookLink> =
        if(searchBehindBook)searchReturns.lastOrNull()?.books.orEmpty() else bookLinks
    private var searchStartedAt = 0L
    private var firstCardMs = -1L
    fun beginSearchMeasurement() {
        searchStartedAt = android.os.SystemClock.elapsedRealtime()
        firstCardMs = -1L
    }
    fun finishSearchMeasurement() {
        if (searchStartedAt == 0L) return
        prefs.edit().putLong("search_first_card_ms", firstCardMs)
            .putLong("search_complete_ms", android.os.SystemClock.elapsedRealtime() - searchStartedAt).apply()
        searchStartedAt = 0L
    }
    fun publishSearch(books:List<BookLink>?=null,message:String?=null,cycle:BookCycle?=null,finished:Boolean=false){
        if (!books.isNullOrEmpty() && firstCardMs < 0 && searchStartedAt > 0)
            firstCardMs = android.os.SystemClock.elapsedRealtime() - searchStartedAt
        if(searchBehindBook){
            val saved=searchReturns.lastOrNull()?:return
            searchReturns=searchReturns.dropLast(1)+saved.copy(
                books=books?:saved.books,status=message?:saved.status,
                cycle=cycle?:saved.cycle,cycleBrowsing=cycle!=null||saved.cycleBrowsing,
                query=cycle?.title?:saved.query,interrupted=if(finished)false else saved.interrupted)
        }else{
            if(books!=null)bookLinks=books
            if(message!=null)status=message
        }
    }
    val playback = AbPlaybackUiState(prefs)
    val library = AbLibraryUiState()
}

internal class AbPlaybackUiState(prefs: android.content.SharedPreferences) {
    var localPlayback by mutableStateOf<PlaybackControl?>(null)
    var playingBook by mutableStateOf("")
    var playingFiles by mutableStateOf<List<File>>(emptyList())
    var currentTrackIndex by mutableStateOf(-1)
    var currentPosition by mutableStateOf(0)
    var currentDuration by mutableStateOf(0)
    var playerChaptersExpanded by mutableStateOf(false)
    var playerSettingsExpanded by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
    var sleepSeconds by mutableStateOf(0)
    var playbackSpeed by mutableStateOf( prefs.getFloat( "playback_speed", 1.0f ) )
    var rewindAfterPauseSec by mutableStateOf( prefs.getInt( "rewind_after_pause_sec", 5 ) )
    var shakeToExtend by mutableStateOf( prefs.getBoolean( "sleep_shake", true ) )
    var schedEnabled by mutableStateOf( prefs.getBoolean( "sleep_sched_enabled", false ) )
    var schedFrom by mutableStateOf( prefs.getInt( "sleep_sched_from", 22 ) )
    var schedTo by mutableStateOf( prefs.getInt( "sleep_sched_to", 6 ) )
    var schedMinutes by mutableStateOf( prefs.getInt( "sleep_sched_minutes", 30 ) )
    var bookmarksVersion by mutableStateOf(0)
    var bookmarksExpanded by mutableStateOf(false)
    var eqSettings by mutableStateOf(EqSettings(0, 0))
    var eqPerBook by mutableStateOf(false)
    var eqAvailable by mutableStateOf(true)
    var eqBookTitle by mutableStateOf("")
    var onlinePlayback by mutableStateOf<PlaybackControl?>(null)
    var onlineTrackTitle by mutableStateOf("")
    var onlineIsPlaying by mutableStateOf(false)
    var onlineIsLoading by mutableStateOf(false)
    var onlineTrackIndex by mutableStateOf(-1)
    var onlinePosition by mutableStateOf(0)
    var onlineDuration by mutableStateOf(0)
    var onlineBookTitle by mutableStateOf("")
}

internal class AbLibraryUiState {
    var libraryTab by mutableStateOf(0)
    var selectedShelf by mutableStateOf("")
    var shelfPickerBook by mutableStateOf("")
    var shelfDeleteConfirm by mutableStateOf("")
    var newShelfName by mutableStateOf("")
    var deleteConfirmationBook by mutableStateOf("")
    var chaptersExpandedBook by mutableStateOf("")
    var downloadStatusUnavailable by mutableStateOf(false)
    var downloadBytesCurrent by mutableStateOf(0L)
    var downloadBytesTotal by mutableStateOf(0L)
    var downloadPercent by mutableStateOf(0)
    var dlFinishedBytes by mutableStateOf(0L)
    var dlFinishedCount by mutableStateOf(0)
    var dlMaxPercent by mutableStateOf(0)
    var coverRepairRunning by mutableStateOf(false)
    var coverRepairStatus by mutableStateOf("")
}
