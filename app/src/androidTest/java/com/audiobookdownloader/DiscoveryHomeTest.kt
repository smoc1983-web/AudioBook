package com.audiobookdownloader

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiscoveryHomeTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    @Test fun failedRefreshKeepsStoredCardsAndOffersRetry(){
        val site="Bookinfo"
        val old=BookLink("Сохранённая книга QA","https://bookinfo.net/qa/books/old")
        val fresh=BookLink("Новая книга QA","https://bookinfo.net/qa/books/new")
        val saved=mapOf(site to SiteSearchResult(listOf(old),fromCache=true))
        var reports by mutableStateOf(mapOf(site to SiteSearchResult(emptyList(),"Сайт недоступен")))
        var refreshes=0
        var opened:BookLink?=null
        compose.setContent {
            AbDiscoveries(reports,saved,abTheme(2),true,{refreshes++;reports=emptyMap()},listOf(site)){opened=it}
        }
        compose.onNodeWithText("На сайтах сейчас").assertExists()
        compose.onNodeWithText(old.title).assertExists()
        compose.onNodeWithText("Сохранённые карточки · доступность уточняется при открытии").assertExists()
        compose.onNodeWithText("Обновить подборку").performClick()
        compose.onNodeWithText(old.title).assertExists()
        compose.onNodeWithText("Загружаем каталоги · 0/1").assertExists()
        assertEquals(1,refreshes)
        compose.runOnIdle{reports=mapOf(site to SiteSearchResult(listOf(fresh)))}
        compose.onNodeWithText(old.title).assertDoesNotExist()
        compose.onNodeWithText(fresh.title).performClick()
        assertEquals(fresh.url,opened?.url)
    }
    @Test fun cacheSurvivesMemoryClearAndEmptyFailureDoesNotReplaceIt()=runBlocking{
        val site="qa-home-"+java.util.UUID.randomUUID()
        val book=BookLink("Home QA","https://bookinfo.net/qa/books/cache")
        AbDiscoveryCache.save(context,site,SiteSearchResult(listOf(book)))
        AbSearchCache.clear()
        val saved=AbDiscoveryCache.read(context,listOf(site))
        assertEquals(listOf(book),saved[site]?.books)
        assertTrue(saved[site]?.fromCache==true)
        AbDiscoveryCache.save(context,site,SiteSearchResult(emptyList(),"timeout"))
        AbSearchCache.clear()
        val restored=AbDiscoveryCache.read(context,listOf(site))
        assertEquals(listOf(book),restored[site]?.books)
        assertEquals(saved,abDiscoveryReports(mapOf(site to SiteSearchResult(emptyList(),"timeout")),restored,listOf(site)))
        assertTrue(abDiscoveryReports(emptyMap(),restored,listOf("different-source")).isEmpty())
    }
    @Test fun initialFailureWithoutCacheOffersManualReload(){
        var requested by mutableStateOf(true)
        var reports by mutableStateOf(mapOf("Bookinfo" to SiteSearchResult(emptyList(),"timeout")))
        compose.setContent {
            AbDiscoveries(reports,emptyMap(),abTheme(2),requested,{requested=true;reports=emptyMap()},listOf("Bookinfo")){}
        }
        compose.onNodeWithText("Не удалось получить карточки. Проверьте соединение и повторите.").assertExists()
        compose.onNodeWithText("Обновить подборку").performClick()
        compose.onNodeWithText("Загружаем каталоги · 0/1").assertExists()
    }
}
