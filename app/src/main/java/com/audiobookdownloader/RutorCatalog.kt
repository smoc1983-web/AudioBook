package com.audiobookdownloader

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

internal data class RutorBook(val name: String, val magnet: String, val torrentId: String, val size: String, val seeds: String)

internal object RutorCatalog {
    private val audio = Regex("""(?i)(аудиокниг|аудиоспектакл|\b(mp3|мр3|m4b|m4a|flac|ogg|opus|aac|wav)\b)""")
    private val id = Regex("""^/torrent/(\d{1,12})/""")

    fun parse(html: String): List<RutorBook> = Jsoup.parse(html).select("#index tr.gai, #index tr.tum").mapNotNull { row ->
        val title = row.selectFirst("a[href^=/torrent/]") ?: return@mapNotNull null
        val magnet = row.selectFirst("a[href^=magnet:]")?.attr("href") ?: return@mapNotNull null
        val number = id.find(title.attr("href"))?.groupValues?.get(1) ?: return@mapNotNull null
        if (!audio.containsMatchIn(title.text()) || runCatching { TorrentEngine.magnetHash(magnet) }.isFailure) return@mapNotNull null
        RutorBook(title.text().take(240),magnet,number,row.select("td").dropLast(1).lastOrNull()?.text().orEmpty(),row.select(".green").text())
    }.distinctBy { TorrentEngine.magnetHash(it.magnet) }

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
