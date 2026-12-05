package com.audiobookdownloader

import android.content.Context

internal object AbSearchTiming {
    private const val STORE = "search_source_timing_v1"
    private const val MAX_AGE = 7 * 86_400_000L

    fun order(context: Context, sources: List<String>, timings: Map<String, Long> = snapshot(context, sources)): List<String> {
        val prefs = context.getSharedPreferences(STORE, 0)
        val health = SourceHealthCache(context)
        val now = System.currentTimeMillis()
        val success = sources.filter { now - prefs.getLong("$it:observed", 0) in 0..MAX_AGE }
            .associateWith { prefs.getInt("$it:success", 50) }
        val playable = sources.filter { now - prefs.getLong("$it:played", 0) in 0..MAX_AGE }.toSet()
        val unavailable = sources.filter { site ->
            val observed = health.get(SourceHealthTarget(site, AbBookSources.home(site)))
            observed != null && (now < observed.retryUntil || SourceHealthRules.fresh(observed.checked, now) &&
                observed.status != SourceHealthRules.Status.RESPONDED && observed.status != SourceHealthRules.Status.BUSY)
        }.toSet()
        return order(sources, timings, success, playable, unavailable)
    }

    fun order(sources: List<String>, timings: Map<String, Long>, success: Map<String, Int> = emptyMap(),
        playable: Set<String> = emptySet(), temporarilyUnavailable: Set<String> = emptySet()): List<String> =
        sources.sortedWith(compareBy<String> { it in temporarilyUnavailable }
            .thenBy { (success[it] ?: 50) < 50 }
            .thenByDescending { it in playable }
            .thenByDescending { (success[it] ?: 50) / 20 }
            .thenBy { timings[it] ?: Long.MAX_VALUE })

    fun playbackStarted(context: Context, book: String, track: ServiceTrack, page: String) {
        if (!isNetworkAudio(track.src) || page.isBlank() || track.editionId.isBlank() ||
            ChapterIdentity.edition(book, page) != track.editionId) return
        val prefs = context.getSharedPreferences("audiobook_downloader", 0)
        if (AbSourceAvailability.hidden(AbSourceAvailability.get(prefs, page)) ||
            AbSourceAvailability.tooSmall(prefs, page) || EditionDownloadRules.isPreview(book, listOf(track.src))) return
        val source = bookSiteName(page)
        if (source in AbBookSources.searchOrder)
            context.getSharedPreferences(STORE, 0).edit().putLong("$source:played", System.currentTimeMillis()).apply()
    }

    fun snapshot(context: Context, sources: List<String>): Map<String, Long> {
        val prefs = context.getSharedPreferences(STORE, 0)
        val now = System.currentTimeMillis()
        return sources.mapNotNull { source ->
            val recent = now - prefs.getLong("$source:at", 0L) in 0..MAX_AGE
            prefs.getLong(source, 0L).takeIf { recent && it > 0 }?.let { source to it }
        }.toMap()
    }

    fun timeout(defaultMs: Long, observedMs: Long?): Long {
        val sample = observedMs?.coerceIn(0L, 100_000L) ?: return defaultMs
        // Extend time for consistently slower sources while keeping the existing floor.
        return (sample * 2).coerceIn(defaultMs, defaultMs + 10_000L)
    }

    @Synchronized fun record(context: Context, source: String, result: SiteSearchResult) {
        if (result.fromCache) return
        val prefs = context.getSharedPreferences(STORE, 0)
        val now = System.currentTimeMillis()
        val previous = if (now - prefs.getLong("$source:observed", 0) in 0..MAX_AGE)
            prefs.getInt("$source:success", 50) else 50
        // Empty search is a valid response. Network errors and timeouts reduce priority.
        val sample = when { result.error.isNotBlank() -> 0; result.books.isEmpty() -> 60; else -> 100 }
        val edit = prefs.edit().putInt("$source:success", (3 * previous + sample) / 4)
            .putLong("$source:observed", now)
        if (result.error.isBlank() && result.durationMs > 0) {
            val recent = now - prefs.getLong("$source:at", 0L) in 0..MAX_AGE
            val old = if (recent) prefs.getLong(source, result.durationMs) else result.durationMs
            edit.putLong(source, (3 * old + result.durationMs) / 4).putLong("$source:at", now)
        }
        edit.apply()
    }
}
