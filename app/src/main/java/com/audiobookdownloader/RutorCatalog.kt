package com.audiobookdownloader

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class RutorBook(val name: String, val magnet: String, val torrentId: String, val size: String, val seeds: String, val page: String = "")

internal data class TorrentEntry(val path: String, val bytes: Long, val audio: Boolean = TorrentEngine.isAudio(path))

/** One search screen owns the verified metadata. Bound both raw bytes and decoded paths. */
internal class RutorMetadataCache(private val fetch:(String)->ByteArray=RutorCatalog::metadata) {
    private data class Entry(val raw:ByteArray,val files:List<TorrentEntry>)
    private val cache=object : android.util.LruCache<String,Entry>(16*1024*1024) {
        override fun sizeOf(key:String,value:Entry)=value.raw.size + value.files.sumOf { 64 + 2*it.path.length }
    }

    fun verifiedBytes(magnet:String):ByteArray? = cache.get(TorrentEngine.magnetHash(magnet))?.raw

    suspend fun files(book:RutorBook):List<TorrentEntry> = withContext(Dispatchers.IO) {
        val hash=TorrentEngine.magnetHash(book.magnet)
        cache.get(hash)?.let { return@withContext it.files }
        val raw=fetch(book.torrentId)
        val files=RutorCatalog.filesFromMetadata(book.magnet,raw)
        cache.put(hash,Entry(raw,files))
        files
    }
}

internal object RutorCatalog {
    suspend fun files(book: RutorBook): List<TorrentEntry> = withContext(Dispatchers.IO) {
        filesFromMetadata(book.magnet,metadata(book.torrentId))
    }

    internal fun filesFromMetadata(magnet: String, bytes: ByteArray): List<TorrentEntry> {
        require(bytes.size in 1..TorrentEngine.maxMetadata) { "Недопустимый размер .torrent" }
        val info = org.libtorrent4j.TorrentInfo(bytes)
        require(info.isValid && info.infoHash().toHex().equals(TorrentEngine.magnetHash(magnet), true)) {
            "Метаданные не совпадают с выбранной раздачей"
        }
        require(info.numFiles() in 1..8192) { "Недопустимое число файлов в раздаче" }
        val storage = info.files()
        return (0 until info.numFiles()).mapNotNull { index ->
            if (storage.fileFlags(index).and_(org.libtorrent4j.FileStorage.FLAG_PAD_FILE).non_zero()) return@mapNotNull null
            val path = storage.filePath(index)
            require(path.length in 1..2048 && path.none { it.isISOControl() }) { "Некорректное имя файла" }
            val flags = storage.fileFlags(index)
            TorrentEntry(path,storage.fileSize(index),TorrentEngine.isAudio(path) &&
                !flags.and_(org.libtorrent4j.FileStorage.FLAG_EXECUTABLE).non_zero() &&
                !flags.and_(org.libtorrent4j.FileStorage.FLAG_SYMLINK).non_zero())
        }
    }

    private val audio = Regex("""(?i)(аудиокниг|аудиоспектакл|\b(mp3|мр3|m4b|m4a|flac|ogg|opus|aac|wav)\b)""")
    private val id = Regex("""^/torrent/(\d{1,12})/""")

    fun parse(html: String): List<RutorBook> = Jsoup.parse(html).select("#index tr.gai, #index tr.tum").mapNotNull { row ->
        val title = row.selectFirst("a[href^=/torrent/]") ?: return@mapNotNull null
        val magnet = row.selectFirst("a[href^=magnet:]")?.attr("href") ?: return@mapNotNull null
        val number = id.find(title.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
        if (!audio.containsMatchIn(title.text()) || runCatching { TorrentEngine.magnetHash(magnet) }.isFailure) return@mapNotNull null
        RutorBook(title.text().take(240),magnet,number,row.select("td").dropLast(1).lastOrNull()?.text().orEmpty(),row.select(".green").text(),
            "https://rutor.info" + title.attr("href"))
    }.distinctBy { TorrentEngine.magnetHash(it.magnet) }

    internal fun coverFromPage(html: String, page: String): String = coverCandidates(html,page).firstOrNull().orEmpty()

    internal fun coverCandidates(html: String, page: String): List<String> {
        val doc = Jsoup.parse(html,page)
        val candidates = mutableListOf<String>()
        val images = doc.select("#details img, #content img[align=left], #content img[align=right], img.cover, img[itemprop=image], .torrent-description img, #description img")
        for (img in images) for (attr in listOf("data-src","data-lazy-src","data-original","src"))
            candidates += img.absUrl(attr)
        candidates += doc.select("meta[property=og:image], meta[name=twitter:image], link[rel=image_src]").map {
            it.absUrl(if(it.tagName()=="link") "href" else "content")
        }
        // Some descriptions wrap their poster in a full-size image link.
        candidates += doc.select("#details a[href], #description a[href]").map { it.absUrl("href") }
            .filter { it.substringBefore('?').lowercase().let{p->p.endsWith(".jpg")||p.endsWith(".jpeg")||p.endsWith(".png")||p.endsWith(".webp")} }
        return candidates.filter { url ->
            NetworkAddressRules.accepts(url) && !isBadCoverUrl(url) &&
                listOf("avatar","smil","sprite","banner","counter","pixel","/icon","/rating").none { url.contains(it,true) }
        }.distinct().take(6)
    }

    internal fun coverUrls(page:String):List<String> {
        var connection:HttpURLConnection?=null
        return try {
            connection=SourceHttp.open(page,mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36","Accept" to "text/html,application/xhtml+xml","Referer" to "https://rutor.info/"),10000,10000)
            if(connection.responseCode !in 200..299) return emptyList()
            val out=java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer=ByteArray(8192)
                while(true) {
                    val count=input.read(buffer)
                    if(count<0)break
                    if(out.size()+count>2*1024*1024)return emptyList()
                    out.write(buffer,0,count)
                }
            }
            coverCandidates(out.toString("UTF-8"),connection.url.toString())
        } catch(_:Exception){emptyList()} finally {connection?.disconnect()}
    }

    suspend fun search(query: String): List<RutorBook> = withContext(Dispatchers.IO) {
        val path = if (query.isBlank()) "knigi" else "search/0/11/0/0/" + Uri.encode(query.trim().take(180))
        val response = Jsoup.connect("https://rutor.info/$path").timeout(15000).maxBodySize(2*1024*1024).execute()
        val html = response.body()
        if (!Jsoup.parse(html).select("div#index, form[action*=search]").any() && !html.contains("ничего не найдено",true))
            throw IOException("Rutor вернул страницу без каталога")
        parse(html)
    }

    fun metadata(number: String): ByteArray {
        require(number.matches(Regex("[0-9]{1,12}")))
        val connection = URL("https://d.rutor.info/download/$number").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 10000
            connection.readTimeout = 12000
            connection.instanceFollowRedirects = false
            if (connection.responseCode != 200) throw IOException("Метаданные Rutor недоступны")
            TorrentEngine.readMetadata(connection.inputStream)
        } finally { connection.disconnect() }
    }
}
