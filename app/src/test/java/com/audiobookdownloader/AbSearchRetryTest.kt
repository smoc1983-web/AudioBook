package com.audiobookdownloader

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AbSearchRetryTest {
    private val book = BookLink("Паутина", "https://example.org/1")
    private val failed = SiteSearchResult(listOf(book), "Источник не ответил вовремя")
    private val reports = linkedMapOf(
        "good" to SiteSearchResult(listOf(book)), "empty" to SiteSearchResult(emptyList()),
        "timeout" to failed, "server" to failed.copy(error = "HTTP 503"),
        "private" to failed.copy(error = "HTTP 403"), "busy" to failed.copy(error = "HTTP 429"),
        "parser" to failed.copy(error = "Ошибка разбора страницы")
    )
    private val plan = AbSearchRetry(5, "Паутина", "", "Андрей Константинов")

    @Test fun onlyTransientFailuresFromEnabledSites() {
        assertEquals(listOf("timeout","server"), plan.targets(5," Паутина ","",reports.keys,reports))
        assertEquals(listOf("server"), plan.targets(5,"Паутина","",setOf("server"),reports))
        assertTrue(plan.targets(5,"Паутина","",setOf("private","busy","parser"),reports).isEmpty())
    }

    @Test fun cannotReuseAnOldSessionOrDifferentQueryOrScope() {
        assertTrue(plan.targets(6,"Паутина","",reports.keys,reports).isEmpty())
        assertTrue(plan.targets(5,"Иная книга","",reports.keys,reports).isEmpty())
        assertTrue(plan.targets(5,"Паутина","server",reports.keys,reports).isEmpty())
    }

    @Test fun retryDoesNotFetchSuccessfulSourcesOrReadTheirCache() = runBlocking {
        val requested = plan.targets(5,"Паутина","",reports.keys,reports)
        val calls = mutableListOf<String>()
        val after = reports.toMutableMap()
        AbSearchCoordinator.refresh(requested, { 2000L }, { error("unexpected cache read") },
            { site ->
                calls += site
                if (site == "timeout") SiteSearchResult(emptyList(), "HTTP 503")
                else SiteSearchResult(listOf(book.copy(url="https://example.org/2")))
            }, { error("unexpected preview") }, { site, result -> after[site] = result },
            priorPreview = reports)
        assertEquals(requested.sorted(), calls.sorted())
        assertSame(reports["good"], after["good"])
        assertEquals(listOf(book), after.getValue("timeout").books)
        assertEquals(listOf("timeout"), plan.targets(5,"Паутина","",reports.keys,after))
    }

    @Test fun retryLabelUsesRussianPlural() {
        assertEquals("Повторить 1 источник", abRetryLabel(1))
        assertEquals("Повторить 3 источника", abRetryLabel(3))
        assertEquals("Повторить 11 источников", abRetryLabel(11))
    }

    @Test fun splitOnlyAnExplicitSeriesAndNamedVolume() {
        val expected = AbVolumeQueries("За последним порогом","Паутина")
        assertEquals(expected, abVolumeQueries("За последним порогом. Книга 7. Паутина"))
        assertEquals(expected, abVolumeQueries("«За последним порогом» — том VII: «Паутина»"))
        for (text in listOf("Толстой — Война и мир","Файролл. Том 1","Глава 2", "https://example.org/Том 2. Книга"))
            assertNull(abVolumeQueries(text))
    }

    @Test fun reverseOnlyKnownTwoPartNames() {
        assertEquals("Васильев Андрей",abReversedPerson("Андрей Васильев"))
        for (name in listOf("", "Автор", "Иван и Пётр", "Андрей, Иван"))
            assertNull(abReversedPerson(name))
    }
}
