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

@Composable
internal fun AbDiscoveryLoaders(reports:Map<String,SiteSearchResult>,sources:List<String> = AbBookSources.searchOrder,
    onResult:(String,SiteSearchResult)->Unit) {
    val latestResult by androidx.compose.runtime.rememberUpdatedState(onResult)
    Box(Modifier.fillMaxWidth().height(1.dp).clipToBounds()) {
        // Fetch one site at a time to limit renderer memory on older phones.
        val next=sources.map{it to AbBookSources.home(it)}
            .firstOrNull { !reports.containsKey(it.first) }
        if(next!=null) key(next.first) {HiddenBookWebView(onFailure={
            latestResult(next.first,SiteSearchResult(emptyList(),it))
        }) {web ->
            AbHomeTask(web,next.second) {latestResult(next.first,it)}
        }}
    }
}

@Composable
internal fun AbDiscoveries(reports:Map<String,SiteSearchResult>,cached:Map<String,SiteSearchResult>,
    theme:AbTheme,requested:Boolean,onLoad:()->Unit,sources:List<String>,onOpen:(BookLink)->Unit) {
    Column {
        AbHeading("На сайтах сейчас",theme)
        val available=remember(reports,cached,sources){abDiscoveryReports(reports,cached,sources)}
        val books=remember(available,sources) {
            // Fresh cards take precedence over older previews, but a failed source
            // never erases its last successful collection.
            val order=sources.sortedBy{available[it]?.fromCache!=false}
            mergeSearchBooks(order.flatMap{available[it]?.books.orEmpty().take(24)}).take(18)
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
            AbButton(if(requested)"Обновить подборку" else "Загрузить подборку",theme,onClick=onLoad)
        }
    }
}
