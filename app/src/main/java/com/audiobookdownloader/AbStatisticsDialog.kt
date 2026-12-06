package com.audiobookdownloader

import android.content.SharedPreferences
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Calendar

internal data class ListeningSummary(val today:Long,val month:Long,val year:Long,val finished:Int,
    val history:List<String>,val authors:List<Pair<String,Long>>,val genres:List<Pair<String,Long>>)

internal fun listeningSummary(prefs:SharedPreferences,date:Calendar):ListeningSummary {
    val today=ListeningStatistics.dayKey(date)
    val days=mutableMapOf<String,Long>()
    val books=mutableListOf<JSONObject>()
    for((key,value) in prefs.all) {
        if(key.startsWith(ListeningStatistics.DAY) && value is Long)days[key.removePrefix(ListeningStatistics.DAY)]=value
        if(key.startsWith(ListeningStatistics.BOOK) && value is String)
            runCatching{JSONObject(value)}.getOrNull()?.let{books.add(it)}
    }
    val authors=mutableMapOf<String,Long>()
    val genres=mutableMapOf<String,Long>()
    for(book in books) {
        val ms=book.optLong("ms")
        val author=book.optString("author")
        if(author.isNotBlank())authors[author]=(authors[author] ?: 0L)+ms
        val list=book.optJSONArray("genres") ?: continue
        for(i in 0 until list.length()) {
            val name=list.optString(i)
            if(name.isNotBlank())genres[name]=(genres[name] ?: 0L)+ms
        }
    }
    fun ranked(values:Map<String,Long>)=values.toList().sortedWith(
        compareByDescending<Pair<String,Long>>{it.second}.thenBy{it.first}).take(5)
    val history=(books.sortedByDescending{it.optLong("last")}.map{it.optString("title")}+getListeningHistory(prefs)).distinct().take(10)
    return ListeningSummary(days[today] ?: 0L,days.filterKeys{it.startsWith(today.take(7))}.values.sum(),
        days.filterKeys{it.startsWith(today.take(4))}.values.sum(),books.count{it.optBoolean("finished")},
        history,ranked(authors),ranked(genres))
}

@Composable
internal fun AbStatisticsDialog(prefs:SharedPreferences,theme:AbTheme,close:()->Unit) {
    var revision by remember{mutableIntStateOf(0)}
    DisposableEffect(prefs) {
        val listener=SharedPreferences.OnSharedPreferenceChangeListener{_,key->
            if(key==null || key=="listening_history" || key.startsWith(ListeningStatistics.DAY) || key.startsWith(ListeningStatistics.BOOK))revision++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose{prefs.unregisterOnSharedPreferenceChangeListener(listener)}
    }
    val summary by produceState<ListeningSummary?>(null,prefs,revision){
        value=withContext(Dispatchers.IO){listeningSummary(prefs,Calendar.getInstance())}
    }
    AbDialog("Статистика прослушивания",theme,close) {
        val s=summary
        if(s==null)Text("Загрузка…",color=theme.muted)
        else {
            for((name,ms) in listOf("Сегодня" to s.today,"В этом месяце" to s.month,"В этом году" to s.year))
                Text(name+" · "+AbBookTimeRules.time(ms),color=theme.text)
            Text("Завершено книг · "+s.finished,color=theme.text)
            for((label,items) in listOf("Популярные авторы" to s.authors,"Популярные жанры" to s.genres)) {
                AbHeading(label,theme)
                if(items.isEmpty())Text("Пока нет данных",color=theme.muted)
                items.forEach{(name,ms)->Text(name+" · "+AbBookTimeRules.time(ms),color=theme.text)}
            }
            AbHeading("История",theme)
            if(s.history.isEmpty())Text("Пока нет прослушанных книг",color=theme.muted)
            s.history.forEach{Text(it,color=theme.text)}
        }
    }
}
