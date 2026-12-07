package com.audiobookdownloader

import kotlinx.coroutines.flow.first
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.clipToBounds

/** Bounded diagnostics: source names, counts, elapsed time and a fixed status only. */
internal object AbDiscoveryDiagnostics {
    private fun prefs(context:android.content.Context)=context.applicationContext.getSharedPreferences("audiobook_diagnostics",0)
    private const val KEY="discovery_home_results_v1"
    @Synchronized fun begin(context:android.content.Context,sources:List<String>) {
        val data=org.json.JSONObject()
        sources.distinct().filter{it in AbBookSources.searchOrder}.forEach{
            data.put(it,org.json.JSONObject().put("status","PENDING").put("count",0).put("ms",0))
        }
        prefs(context).edit().putString(KEY,data.toString()).putLong(KEY+"_at",System.currentTimeMillis()).apply()
    }
    @Synchronized fun record(context:android.content.Context,site:String,result:SiteSearchResult){
        if(site !in AbBookSources.searchOrder)return
        val p=prefs(context)
        val data=try{org.json.JSONObject(p.getString(KEY,"{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
        val status=when {
            result.books.isNotEmpty()->"OK"
            result.error.contains("нет доступных карточек")->"EMPTY"
            result.error.contains("Браузер")->"BROWSER"
            else->AbSearchDiagnosticReport.status(result.error,0)
        }
        data.put(site,org.json.JSONObject().put("status",status).put("count",result.books.size.coerceIn(0,24))
            .put("ms",result.durationMs.coerceIn(0L,30000L)))
        p.edit().putString(KEY,data.toString()).apply()
    }
    fun report(context:android.content.Context):String{
        val p=prefs(context)
        val data=try{org.json.JSONObject(p.getString(KEY,"{}").orEmpty())}catch(_:Exception){org.json.JSONObject()}
        val allowed=setOf("PENDING","OK","EMPTY","BROWSER","ACCESS","RATE_LIMIT","TIMEOUT","SERVER","FORM","PARSE","PARTIAL","ERROR")
        return buildString {
            append("\n=== Загрузка подборки «На сайтах сейчас» ===\n")
            val at=p.getLong(KEY+"_at",0L)
            if(at>0)append("Начало: ").append(java.util.Date(at)).append('\n')
            if(data.length()==0)append("Проверок пока нет.\n")
            for(site in AbBookSources.searchOrder){
                val row=data.optJSONObject(site)?:continue
                append(site).append(": ").append(row.optString("status").takeIf{it in allowed}?:"ERROR")
                    .append("; карточек=").append(row.optInt("count").coerceIn(0,24))
                    .append("; мс=").append(row.optLong("ms").coerceIn(0L,30000L)).append('\n')
            }
        }
    }
}

/** Home recommendations have their own cache keys; never confuse them with a search query. */
internal object AbDiscoveryCache {
    private const val QUERY="home-catalogue-v1"
    private fun key(site:String)="discovery:"+site
    suspend fun read(context:android.content.Context,sites:List<String>):Map<String,SiteSearchResult> {
        val result=linkedMapOf<String,SiteSearchResult>()
        for(site in sites){
            AbSearchCache.getPreview(context,key(site),QUERY)?.takeIf{it.books.isNotEmpty()}?.let{
                result[site]=it.copy(fromCache=true)
            }
        }
        return result
    }
    suspend fun save(context:android.content.Context,site:String,result:SiteSearchResult){
        if(result.books.isEmpty()||result.error.isNotBlank())return
        AbSearchCache.put(context,key(site),QUERY,result.copy(books=result.books.take(24),fromCache=false))
    }
}

internal fun abDiscoveryReports(fresh:Map<String,SiteSearchResult>,cached:Map<String,SiteSearchResult>,
    sources:List<String>):Map<String,SiteSearchResult> =
    sources.mapNotNull{site->
        val report=fresh[site]?.takeIf{it.books.isNotEmpty()}
            ?:cached[site]?.takeIf{it.books.isNotEmpty()}?.copy(fromCache=true)
        report?.let{site to it}
    }.toMap()

// Home is independent from the currently selected search-site filter.
internal fun abDiscoverySources(prefs:android.content.SharedPreferences):List<String> =
    AbBookSources.enabled(prefs).distinct()

internal fun abDiscoveryPending(reports:Map<String,SiteSearchResult>,sources:List<String>):List<String> =
    sources.distinct().filterNot { it in reports }.take(2)

/** Interleave sources so a large catalogue cannot hide every other site's cards. */
internal fun abDiscoveryCards(available:Map<String,SiteSearchResult>,sources:List<String>):List<BookLink> {
    val groups=sources.distinct().sortedBy{available[it]?.fromCache!=false}
        .map{available[it]?.books.orEmpty().take(24)}
    val ordered=(0 until 24).flatMap{index->groups.mapNotNull{it.getOrNull(index)}}
    return mergeSearchBooks(ordered).take(18)
}

@Composable
internal fun AbDiscoveryLoaders(reports:Map<String,SiteSearchResult>,sources:List<String> = AbBookSources.searchOrder,
    navigate:(android.webkit.WebView,String)->Unit={web,address->web.loadUrl(address)},
    onResult:(String,SiteSearchResult)->Unit) {
    val latestResult by androidx.compose.runtime.rememberUpdatedState(onResult)
    Box(Modifier.fillMaxWidth().height(1.dp).clipToBounds()) {
        // A slow or unreachable source must not block other catalogues.
        // Limit renderer pressure after the native Chromium crash; at most two browsers.
        abDiscoveryPending(reports,sources).forEach { site -> key(site) {
            var delivered by remember { androidx.compose.runtime.mutableStateOf(false) }
            fun deliver(result:SiteSearchResult) {
                if(!delivered) { delivered=true;latestResult(site,result) }
            }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(27_000L)
                deliver(SiteSearchResult(emptyList(),"Каталог не ответил",durationMs=27_000L))
            }
            if(!delivered) HiddenBookWebView(onFailure={
                deliver(SiteSearchResult(emptyList(),it))
            }) {web ->
                AbHomeTask(web,AbBookSources.home(site),navigate) {deliver(it)}
            }
        } }
    }
}

@Composable
internal fun AbDiscoveries(reports:Map<String,SiteSearchResult>,cached:Map<String,SiteSearchResult>,
    theme:AbTheme,requested:Boolean,onLoad:()->Unit,sources:List<String>,onOpen:(BookLink)->Unit) {
    Column {
        AbHeading("На сайтах сейчас",theme)
        val available=remember(reports,cached,sources){abDiscoveryReports(reports,cached,sources)}
        val books=remember(available,sources) {
            abDiscoveryCards(available,sources)
        }
        val completed=sources.count{it in reports}
        val loading=requested && completed<sources.size
        if(books.isNotEmpty()) {
            if(available.values.any{it.fromCache})Text("Сохранённые карточки · доступность уточняется при открытии",
                color=theme.muted,fontSize=12.sp)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                items(books,key={it.url}) {book -> AbPoster(BookRef(book.title,book.url,book.coverUrl),null,theme,null,
                    Modifier.width(118.dp)){onOpen(book)} }
            }
        }
        if(loading)Text("Загружаем каталоги · $completed/${sources.size}",color=theme.muted,fontSize=12.sp)
        else {
            if(books.isEmpty())Text(if(!requested)"Подборку можно загрузить отдельно. Поиск и библиотека доступны."
                else "Не удалось получить карточки. Проверьте соединение и повторите.",color=theme.muted,fontSize=12.sp)
            val failures=sources.filter{reports[it]?.books?.isEmpty()==true}
            if(failures.isNotEmpty())Text("Не получили карточки: "+failures.joinToString(", "),
                color=theme.muted,fontSize=12.sp)
            AbButton(if(requested)"Обновить подборку" else "Загрузить подборку",theme,onClick=onLoad)
        }
    }
}
