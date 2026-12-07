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
    @Test fun homeUsesEnabledSourcesInsteadOfSingleSearchFilter(){
        val prefs=context.getSharedPreferences("qa-discovery-source-selection",0)
        try {
            prefs.edit().putBoolean("predanie_source_added",true)
                .putStringSet("search_enabled_sources",setOf("Bookinfo","Книгоблуд"))
                .putString("search_source","Bookinfo").commit()
            val sources=abDiscoverySources(prefs)
            assertEquals(setOf("Bookinfo","Книгоблуд"),sources.toSet())
            assertEquals(listOf("Книгоблуд"),abDiscoveryPending(
                mapOf("Bookinfo" to SiteSearchResult(emptyList(),"timeout")),sources))
            assertEquals(2,abDiscoveryPending(emptyMap(),AbBookSources.searchOrder).size)
        }finally{prefs.edit().clear().commit()}
    }
    @Test fun homeCardsIncludeOtherSitesEvenWithLargeFirstCatalogue(){
        val sources=listOf("Bookinfo","Книгоблуд")
        val many=(1..24).map{BookLink("Bookinfo volume $it","https://bookinfo.net/qa/books/$it")}
        val other=BookLink("Книга другого сайта","https://mob.knigoblud.club/qa")
        val cards=abDiscoveryCards(mapOf(sources[0] to SiteSearchResult(many),
            sources[1] to SiteSearchResult(listOf(other))),sources)
        assertTrue(cards.any{it.url==other.url})
        assertTrue(cards.size<=18)
    }
    @Test(timeout=90000) fun actualParallelCataloguesFinishAndAdvanceAfterEmptySite(){
        val sites=listOf("Bookinfo","Книгоблуд",AbBookSources.AUDIO_ONLINE)
        var reports by mutableStateOf<Map<String,SiteSearchResult>>(emptyMap())
        val navigated=mutableListOf<String>()
        compose.setContent {
            AbDiscoveryLoaders(reports,sites,navigate={web,home->
                navigated.add(home)
                val html=when(home){
                    AbBookSources.home("Bookinfo")->"""<html><body><main><article class="book-card"><h2><a href="https://bookinfo.net/fiction/qa/fixture">Контрольная книга каталога</a></h2></article></main></body></html>"""
                    AbBookSources.home(AbBookSources.AUDIO_ONLINE)->"""<html><body><main><article class="shortstory"><h2><a href="https://audiokniga-online.ru/1234-test.html">Контрольная аудиокнига</a></h2></article></main></body></html>"""
                    else->"<html><body>Нет карточек</body></html>"
                }
                web.loadDataWithBaseURL(home,html,"text/html","UTF-8",null)
            }){site,result->reports=reports+(site to result)}
        }
        compose.waitUntil(75000){reports.size==sites.size}
        compose.runOnIdle {
            assertEquals(sites.map{AbBookSources.home(it)}.toSet(),navigated.toSet())
            assertEquals(3,navigated.size)
            assertTrue(reports.getValue("Bookinfo").books.isNotEmpty())
            assertTrue(reports.getValue("Книгоблуд").books.isEmpty())
        }
    }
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

    @Test(timeout=45000) fun actualHomeBrowserParsesRegisteredSiteFixture(){
        androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use{scenario->
            lateinit var activity:MainActivity
            scenario.onActivity{activity=it}
            val home="https://bookinfo.net/"
            val address=home+"fiction/qa/fixture"
            val html="""<html><body><main><article class="book-card"><h2><a href="$address">Контрольная книга каталога</a></h2></article></main></body></html>"""
            runBlocking{
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main){
                    var browser:android.webkit.WebView?=null
                    var task:AbHomeTask?=null
                    try{
                        val report=kotlinx.coroutines.withTimeout(35000L){
                            kotlinx.coroutines.suspendCancellableCoroutine<SiteSearchResult>{reply->
                                fun deliver(result:SiteSearchResult){if(reply.isActive)reply.resumeWith(Result.success(result))}
                                browser=abCreateBrowser(activity,{deliver(SiteSearchResult(emptyList(),it))}){
                                    settings.javaScriptEnabled=true
                                    task=AbHomeTask(this,home,{web,base->
                                        web.loadDataWithBaseURL(base,html,"text/html","UTF-8",null)
                                    }){deliver(it)}
                                }
                            }
                        }
                        assertTrue(report.error,report.error.isBlank())
                        assertTrue(report.books.any{it.title=="Контрольная книга каталога"&&it.url==address})
                        assertTrue(report.durationMs>0)
                    }finally{task?.close();browser?.let{AbWebViews.release(it)}}
                }
            }
        }
    }

    @Test fun discoveryDiagnosticExportsOnlyRegisteredSourcesAndTechnicalMetrics(){
        val isolated=object:android.content.ContextWrapper(context){
            override fun getApplicationContext():Context=this
            override fun getSharedPreferences(name:String,mode:Int)=context.getSharedPreferences("qa-discovery-privacy-"+name,mode)
        }
        try{
            AbDiscoveryDiagnostics.begin(isolated,listOf("Bookinfo","Книгоблуд"))
            AbDiscoveryDiagnostics.record(isolated,"Bookinfo",SiteSearchResult(emptyList(),"HTTP 403 https://private.invalid/token",durationMs=321L))
            val report=AbDiscoveryDiagnostics.report(isolated)
            assertTrue(report.contains("Bookinfo: ACCESS; карточек=0; мс=321"))
            assertTrue(report.contains("Книгоблуд: PENDING"))
            assertFalse(report.contains("private.invalid"))
            assertFalse(report.contains("token"))
        }finally{isolated.getSharedPreferences("audiobook_diagnostics",0).edit().clear().commit()}
    }
}
