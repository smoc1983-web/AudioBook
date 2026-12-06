package com.audiobookdownloader

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToLong

/** The service passes native positions and monotonic sample times, including explicit discontinuities. */
internal class ListeningMeter {
    private var previousAt=-1L
    private var previousPosition=0
    private var recentAdvance=-1L
    private var verifiedPosition=0
    private var verifiedSpeed=1f

    fun reset(){previousAt=-1;recentAdvance=-1;verifiedPosition=0}

    fun sample(now:Long,position:Int,speed:Float):Long {
        val elapsed=now-previousAt
        val advance=position.toLong()-previousPosition
        val continuous=previousAt>=0 && elapsed in 1..5000 && speed.isFinite() && speed>0 &&
            advance>0 && advance<=elapsed*speed+250
        previousAt=now
        previousPosition=position
        if(!continuous)return 0
        recentAdvance=now
        verifiedPosition=position;verifiedSpeed=speed
        return minOf(elapsed,(advance.toDouble()/speed).roundToLong())
    }

    fun reachedEnd(now:Long,duration:Int):Boolean {
        val tolerance=minOf(1200,duration/10)
        return duration>0 && recentAdvance>=0 && now-recentAdvance in 0..1500 &&
            verifiedPosition.toLong() in (duration.toLong()-tolerance)..(duration+250L) &&
            duration-verifiedPosition <= (now-recentAdvance)*verifiedSpeed+100
    }
}

internal class ListeningStatistics(private val prefs:SharedPreferences) {
    companion object {
        const val DAY="listening_day_v1_"
        const val BOOK="listening_edition_v1_"
        fun dayKey(c:Calendar)=String.format(Locale.ROOT,"%04d-%02d-%02d",
            c.get(Calendar.YEAR),c.get(Calendar.MONTH)+1,c.get(Calendar.DAY_OF_MONTH))
    }

    private val pending=linkedMapOf<String,Long>()
    private var title=""
    private var edition=""
    private var day=""
    private var start=0L
    private var end=0L
    private var lastWall=0L
    private var pendingMs=0L

    private fun setDay(time:Long) {
        val c=Calendar.getInstance().apply{timeInMillis=time}
        day=dayKey(c)
        c.set(Calendar.HOUR_OF_DAY,0);c.set(Calendar.MINUTE,0);c.set(Calendar.SECOND,0);c.set(Calendar.MILLISECOND,0)
        start=c.timeInMillis
        c.add(Calendar.DATE,1);end=c.timeInMillis
    }

    fun add(book:String,id:String,ms:Long,wall:Long) {
        if(ms<=0 || book.isBlank() || id.isBlank())return
        if(edition!=id){flush();title=book;edition=id}
        var from=wall-ms
        while(from<wall) {
            if(from !in start until end)setDay(from)
            val until=minOf(wall,end)
            pending[day]=(pending[day] ?: 0L)+until-from
            from=until
        }
        pendingMs+=ms;lastWall=wall
        if(pendingMs>=15_000)flush()
    }

    fun flush(finished:Boolean=false) {
        if(edition.isEmpty() || (pendingMs==0L && !finished))return
        val key=BOOK+edition
        val row=runCatching{JSONObject(prefs.getString(key,"{}") ?: "{}")}.getOrNull()
        if(row==null){pending.clear();pendingMs=0;return}
        val edit=prefs.edit()
        pending.forEach{(date,ms)->edit.putLong(DAY+date,prefs.getLong(DAY+date,0)+ms)}
        if(!row.has("title") || row.optString("author").isEmpty() || !row.has("genres")) {
            val catalog=abStoredCatalog(prefs,title)
            val compatible=catalog.url.isNotBlank() && ChapterIdentity.edition(title,catalog.url)==edition
            val override=BookMetadata.ref(prefs,BookRef(title,"","",edition),null)
            val author=if(compatible)override.author.ifBlank{catalog.author}
                else BookMetadata.snapshot(prefs,LibraryRecordRules.bookId(edition)).display?.author.orEmpty()
            if(author.isNotBlank())row.put("author",author)
            if(compatible)row.put("genres",JSONArray(catalog.genres.distinct()))
        }
        row.put("title",title).put("ms",row.optLong("ms")+pendingMs).put("last",lastWall)
        if(finished)row.put("finished",true)
        edit.putString(key,row.toString()).apply()
        pending.clear();pendingMs=0
    }
}
