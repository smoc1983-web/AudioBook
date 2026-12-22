package com.audiobookdownloader

import android.content.Context
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ShelfSourceTest {
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun freshAndPersistedCardsUseTheSameEditionCheck()=runBlocking {
        for(site in AbBookSources.searchOrder){
            val key="qa-shelf-$site"
            val card=BookLink("Роман. Том 2",AbBookSources.home(site)+"qa",narrator="Иван Петров")
            val result=SiteSearchResult(listOf(card))
            AbDiscoveryCache.save(context,key,result)
            AbSearchCache.clear()
            val stored=AbDiscoveryCache.read(context,listOf(key))
            for(report in listOf(result,stored.getValue(key))){
                val selected=report.books.single()
                assertEquals(site,card.narrator,selected.narrator)
                val open=AbBookOpen(selected,card.url)
                assertNull(site,abEditionProblem(open,card.url,card.title,"",card.narrator))
                assertNotNull(site,abEditionProblem(open,card.url,"Роман. Том 3",""))
                assertNotNull(site,abEditionProblem(open,card.url,card.title,"","Другой Чтец"))
            }
        }
        assertTrue(abSourceHttpMessage(403).contains("доступ"))
        assertTrue(abSourceHttpMessage(503).contains("позже"))
    }

    // Only the explicit candidate run requests external observations. A network failure
    // must not be reported as playback. No stream URLs, cookies or exception text in CI.
    @Test(timeout=740000) fun reportCandidateSources(){
        if(InstrumentationRegistry.getArguments().getString("shelf_live")!="1")return
        ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            lateinit var activity:Context
            scenario.onActivity { activity=it }
            for((index,site) in AbBookSources.searchOrder.withIndex()){
                val outcome=runBlocking {
                    withTimeoutOrNull(24000L){ observe(activity,site) } ?: "timeout"
                }
                InstrumentationRegistry.getInstrumentation().sendStatus(2,android.os.Bundle().apply{
                    putString("shelf","SHELF_${index}_$outcome")
                })
            }
        }
    }

    private suspend fun observe(activity:Context,site:String):String {
        val book=withContext(Dispatchers.Main){
            var browser:android.webkit.WebView?=null
            var task:AbHomeTask?=null
            try {
                val report=suspendCancellableCoroutine<SiteSearchResult>{ reply ->
                    fun deliver(value:SiteSearchResult){if(reply.isActive)reply.resumeWith(Result.success(value))}
                    browser=abCreateBrowser(activity,{deliver(SiteSearchResult(emptyList(),it))}){
                        settings.javaScriptEnabled=true
                        settings.domStorageEnabled=true
                        settings.loadsImagesAutomatically=false
                        task=AbHomeTask(this,AbBookSources.home(site),{web,url->web.loadUrl(url)}){deliver(it)}
                    }
                }
                report.books.firstOrNull{it.url=="https://pda.izib.uk/art147053"} ?: report.books.firstOrNull()
            } finally {task?.close();browser?.let{AbWebViews.release(it)}}
        } ?: return "no_card"
        val loaded=withContext(Dispatchers.Main){abProbePlaylist(activity,book.url)} ?: return "no_playlist"
        fun matches(card:BookLink,direct:Boolean=false)=abEditionProblem(AbBookOpen(card,card.url,direct),
            loaded.page.ifBlank{card.url},loaded.title,loaded.author,loaded.narrator,loaded.preview)==null
        if(!matches(book)){
            val problem=abEditionProblem(AbBookOpen(book,book.url),loaded.page.ifBlank{book.url},
                loaded.title,loaded.author,loaded.narrator,loaded.preview).orEmpty()
            return when {
                problem.contains("чтец") -> "voice_mismatch"
                problem.contains("Адрес") -> "redirect_mismatch"
                !abOpenedBookMatches(book.copy(author=""),loaded.title,"") -> "title_mismatch"
                else -> "author_mismatch"
            }
        }
        val direct=if(matches(BookLink("",book.url),true))"direct" else "redirect"
        val tracks=loaded.player.tracks
        if(EditionDownloadRules.isPreviewPlaylist(loaded.title,tracks.map{it.src},tracks.map{it.title}))return "demo"
        // The player reads the book page to construct the normal request headers.
        val title=cleanBookTitle(loaded.title)
        val page=loaded.page.ifBlank{book.url}
        context.getSharedPreferences("audiobook_downloader",0).edit().putString(bookUrlKey(title),page).apply()
        val playback=try {
            PlaybackService.play(context,title,"online",tracks.take(2).map{
                ServiceTrack(it.title,it.src,it.duration*1000,ChapterIdentity.edition(title,page))
            },0)
            when {
                !advanced(title,0) -> "no_start"
                tracks.size==1 -> "single"
                else -> {
                    PlaybackService.command(context,PlaybackService.ACTION_NEXT)
                    if(advanced(title,1))"next" else "first_only"
                }
            }
        }finally{PlaybackService.stop(context,true)}
        val search=withTimeoutOrNull(4500L){
            withContext(Dispatchers.Main){
                abSearchOneSource(activity,site,book.title,context.getSharedPreferences("audiobook_downloader",0))
            }
        }
        val hit=search?.books?.firstOrNull{it.url==book.url}
        val result=when{hit==null->"unconfirmed";matches(hit)->"match";else->"different"}
        val sample=if(book.url=="https://pda.izib.uk/art147053")"_reported" else ""
        return "${playback}_${direct}_$result$sample"
    }

    private suspend fun advanced(title:String,index:Int):Boolean=withTimeoutOrNull(if(index==0)12000L else 7000L){
        var playing=false
        while(!playing){
            delay(100)
            val state=PlaybackService.state.value
            if(state.bookTitle==title&&state.trackIndex==index){
                if(state.error.isNotBlank())return@withTimeoutOrNull false
                playing=state.isPlaying&&!state.isLoading&&state.positionMs>250
            }
        }
        true
    }==true
}
