package com.audiobookdownloader

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

/** Independent, bounded source work. A slow/erroring site cannot cancel successful neighbours. */
internal object AbSearchCoordinator {
    suspend fun search(sources: List<String>, timeoutMs: (String)->Long,
        fetch: suspend (String)->SiteSearchResult, report: suspend (String,SiteSearchResult)->Unit) = search(sources,timeoutMs,fetch,Semaphore(4),report)

    suspend fun search(sources: List<String>, timeoutMs: (String)->Long,
        fetch: suspend (String)->SiteSearchResult, slots:Semaphore,
        report: suspend (String,SiteSearchResult)->Unit) = supervisorScope {
        // Reports mutate shared search/UI state; keep callbacks sequential even if they suspend.
        val delivery=Mutex()
        sources.distinct().map {site ->
            val enqueued=System.nanoTime()
            async {
            val measured=slots.withPermit {
                val started=System.nanoTime()
                val result=try {withTimeout(timeoutMs(site)) {fetch(site)}}
                catch(error: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    SiteSearchResult(emptyList(),"Источник не ответил вовремя. Остальные результаты сохранены.")
                } catch(error: CancellationException) {throw error}
                catch(error: Exception) {SiteSearchResult(emptyList(),"Не удалось выполнить поиск на этом сайте")}
                currentCoroutineContext().ensureActive()
                val elapsed=((System.nanoTime()-started)/1_000_000L).coerceIn(0L,300_000L)
                result.copy(durationMs=elapsed,queueMs=((started-enqueued)/1_000_000L).coerceAtLeast(0))
            }
            // The browser is closed. Slow delivery must not occupy a network slot.
            delivery.withLock { report(site,measured) }
        }}.awaitAll()
        Unit
    }

    /** Read the disk cache concurrently, retaining the configured source order. */
    suspend fun cachedPreview(sources:List<String>,cached:suspend (String)->SiteSearchResult?):Map<String,SiteSearchResult> = coroutineScope {
        val slots=Semaphore(4)
        sources.distinct().map {site->async {
            slots.withPermit {cached(site)?.let{site to it.copy(fromCache=true)}}
        }}.awaitAll().filterNotNull().toMap()
    }

    /**
     * Show local metadata before network I/O, then report one final result per source.
     * A temporary failure must not erase previously saved books.
     */
    suspend fun refresh(sources: List<String>, timeoutMs: (String)->Long,
        cached: suspend (String)->SiteSearchResult?,
        fetch: suspend (String)->SiteSearchResult,
        preview: suspend (Map<String,SiteSearchResult>)->Unit,
        report: suspend (String,SiteSearchResult)->Unit,
        priorPreview: Map<String,SiteSearchResult>? = null,
        observeFresh: (String,SiteSearchResult)->Unit = {_,_->}) {
        val saved=priorPreview ?: cachedPreview(sources,cached)
        if(priorPreview==null && saved.isNotEmpty())preview(saved.toMap())
        search(sources,timeoutMs,fetch){site,fresh->
            observeFresh(site,fresh)
            val old=saved[site]
            val result=if(old!=null && old.books.isNotEmpty() && fresh.error.isNotBlank()){
                if(fresh.books.isEmpty())old.copy(error=fresh.error,fromCache=true,durationMs=fresh.durationMs,queueMs=fresh.queueMs)
                else fresh.copy(books=(fresh.books+old.books).distinctBy{it.url},fromCache=true)
            }else fresh
            report(site,result)
        }
    }
}

internal fun abSearchStatus(error:String, count:Int):String {
    val message=error.lowercase(java.util.Locale.ROOT)
    return when {
        message.contains("403")||message.contains("401")||message.contains("проверки соединения")||
            message.contains("captcha")||message.contains("ограничен") -> "ACCESS"
        message.contains("429") -> "RATE_LIMIT"
        message.contains("вовремя")||message.contains("не ответил")||message.contains("тайм") -> "TIMEOUT"
        message.contains("http 5")||message.contains("ошибка сервера") -> "SERVER"
        message.contains("форма поиска") -> "FORM"
        (message.contains("разбор страницы")||message.contains("разбора страницы")) -> "PARSE"
        message.contains("ещё страницы")||message.contains("еще страницы") -> "PARTIAL"
        message.isNotBlank() -> "ERROR"
        count>0 -> "OK"
        else -> "EMPTY"
    }
}

/** Only the search that produced these reports may reuse the author's constraint. */
internal data class AbSearchRetry(
    val id: Int, val query: String, val scope: String, val author: String,
    val sites: List<String> = emptyList()
) {
    fun targets(currentId: Int, input: String, source: String, enabled: Collection<String>,
                reports: Map<String, SiteSearchResult>): List<String> {
        if (id != currentId || query != input.trim() || scope != source) return emptyList()
        return reports.filter { (site, report) ->
            site in enabled && when (abSearchStatus(report.error, report.books.size)) {
                "TIMEOUT", "SERVER" -> true
                "ERROR" -> report.error == "Не удалось выполнить поиск на этом сайте" ||
                    report.error.contains("timeout", ignoreCase = true)
                else -> false
            }
        }.keys.toList()
    }
}

internal fun abRetryLabel(count: Int): String {
    val noun = when {
        count % 100 in 11..14 -> "источников"
        count % 10 == 1 -> "источник"
        count % 10 in 2..4 -> "источника"
        else -> "источников"
    }
    return "Повторить $count $noun"
}

internal data class AbVolumeQueries(val series: String, val volume: String)

private val volumeMarker = Regex(
    """(?:^|[\s.:,–—-])(?:том|книга|часть)\s+(?:[0-9]{1,4}|[IVXLCDM]{1,8})[\s.:,–—-]+""", RegexOption.IGNORE_CASE
)

internal fun abVolumeQueries(input: String): AbVolumeQueries? {
    if (input.length !in 5..240 || "://" in input) return null
    val marker = volumeMarker.find(input) ?: return null
    fun title(value: String) = value.trim { it.isWhitespace() || it in "«»“”\".:,–—-" }
    val series = title(input.substring(0, marker.range.first))
    val volume = title(input.substring(marker.range.last + 1))
    if (series.none(Char::isLetter) || volume.none(Char::isLetter) || series.equals(volume,true)) return null
    return AbVolumeQueries(series, volume)
}

private val personPart = Regex("""\p{L}[\p{L}’-]*""")
internal fun abReversedPerson(person: String): String? {
    val words = person.trim().split(Regex("\\s+"))
    if (words.size != 2 || !words.all(personPart::matches)) return null
    return words.reversed().joinToString(" ")
}
