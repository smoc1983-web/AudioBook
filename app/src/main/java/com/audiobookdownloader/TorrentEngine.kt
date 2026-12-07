package com.audiobookdownloader

import android.net.Uri
import android.os.SystemClock
import java.io.File
import java.io.InputStream
import java.io.IOException
import kotlinx.coroutines.*
import org.libtorrent4j.*
import org.libtorrent4j.swig.settings_pack
import org.libtorrent4j.swig.torrent_flags_t

internal object TorrentEngine {
    const val maxMetadata = 4 * 1024 * 1024
    const val maxAudioFiles = 5000
    const val maxBooks = 256
    const val spaceReserve = 64L * 1024 * 1024
    data class BookGroup(val title: String, val tracks: List<Track>)
    fun groups(title: String, tracks: List<Track>): List<BookGroup> {
        require(tracks.isNotEmpty())
        val folders = tracks.map { it.path.substringBeforeLast('/', "").split('/').filter(String::isNotEmpty) }
        val common = folders.first().takeWhileIndexed { index, part -> folders.all { it.getOrNull(index) == part } }.size
        val grouped = tracks.groupBy { it.path.split('/').dropLast(1).getOrNull(common).orEmpty() }
        require(grouped.size <= maxBooks) { "В раздаче больше 256 папок книг. Выберите отдельную папку." }
        if(grouped.size == 1) return listOf(BookGroup(title,tracks))
        return grouped.entries.sortedWith { x,y -> SharedAudioRules.compare(x.key,y.key) }.map { (folder,files) ->
            BookGroup(if(folder.isBlank()) title else folder, files)
        }
    }
    private inline fun <T> List<T>.takeWhileIndexed(predicate: (Int,T)->Boolean): List<T> {
        var count=0
        while(count<size && predicate(count,this[count])) count++
        return take(count)
    }
    fun requiredSpace(total: Long, remaining: Long): Long {
        require(total>=0 && remaining in 0..total)
        return Math.addExact(Math.addExact(total,remaining),spaceReserve)
    }
    private val extensions = setOf("mp3","m4b","m4a","aac","flac","ogg","opus","wav")
    private val hexHash = Regex("[a-f0-9]{40}")

    fun magnetHash(link: String): String {
        require(link.length <= 8192 && link.startsWith("magnet:?", true)) { "Нужна magnet-ссылка BitTorrent" }
        val hashes = link.substringAfter('?').split('&').filter { it.startsWith("xt=", true) }
            .map { Uri.decode(it.substringAfter('=')).lowercase() }.filter { it.startsWith("urn:btih:") }
            .map { it.removePrefix("urn:btih:") }.distinct()
        val hash = hashes.singleOrNull() ?: throw IllegalArgumentException("Нужна magnet-ссылка с одним хешем BTIH")
        if (hexHash.matches(hash)) return hash
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        require(hash.length == 32 && hash.all { it in alphabet }) { "Некорректный хеш BTIH" }
        var bits = 0
        var buffer = 0
        val hex = "0123456789abcdef"
        return buildString {
            for (letter in hash) {
                buffer = (buffer shl 5) or alphabet.indexOf(letter)
                bits += 5
                while (bits >= 4) {
                    bits -= 4
                    append(hex[(buffer ushr bits) and 15])
                }
            }
        }
    }

    fun readMetadata(input: InputStream): ByteArray = input.use {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            require(count > 0 && out.size() + count <= maxMetadata) { "Файл .torrent превышает 4 МиБ" }
            out.write(buffer,0,count)
        }
        out.toByteArray().also { bytes -> require(bytes.isNotEmpty()) { "Пустой файл .torrent" } }
    }

    data class Track(val index: Int, val path: String, val size: Long)
    fun isAudio(path: String) = path.substringAfterLast('.', "").lowercase() in extensions

    fun tracks(info: TorrentInfo, payload: File, selected: Set<String>? = null, enforceLimit: Boolean = true): List<Track> {
        require(info.isValid && info.numFiles() in 1..8192) { "Некорректный список файлов раздачи" }
        val storage = info.files()
        val seen = HashSet<String>()
        val audio = mutableListOf<Track>()
        for (i in 0 until info.numFiles()) {
            val path = storage.filePath(i)
            val flags = storage.fileFlags(i)
            require(!flags.and_(FileStorage.FLAG_SYMLINK).non_zero()) { "Раздача содержит символьную ссылку" }
            require(path.length in 1..2048 && path.none { it.code < 32 || it == '\\' } &&
                path.split('/').none { it.isEmpty() || it == "." || it == ".." } &&
                File(payload,path).canonicalFile == File(payload.canonicalFile,path) && seen.add(path)) {
                "Недопустимый путь в раздаче"
            }
            if (flags.and_(FileStorage.FLAG_PAD_FILE).non_zero() || flags.and_(FileStorage.FLAG_EXECUTABLE).non_zero()) continue
            if (!isAudio(path) || selected != null && path !in selected) continue
            val size = storage.fileSize(i)
            require(size in 1..SharedAudioRules.MAX_FILE) { "Размер аудиофайла вне диапазона 1 байт – 2 ГиБ" }
            audio.add(Track(i,path,size))
        }
        require(selected == null || audio.map { it.path }.toSet() == selected) { "Выбранные аудиофайлы отсутствуют в раздаче" }
        require(audio.isNotEmpty()) { "В раздаче нет поддерживаемых аудиофайлов" }
        require(!enforceLimit || audio.size <= maxAudioFiles) {
            "Больше 5000 аудиофайлов. Выберите отдельную книгу или папку."
        }
        return audio.sortedWith { a,b -> SharedAudioRules.compare(a.path,b.path) }
    }

    fun settings() = SettingsPack().listenInterfaces("0.0.0.0:0,[::]:0").uploadRateLimit(64*1024)
        .setInteger(settings_pack.int_types.max_metadata_size.swigValue(),maxMetadata)

    suspend fun metadata(magnet: String, temp: File): ByteArray = withContext(Dispatchers.IO) {
        val session = SessionManager()
        try {
            session.start(SessionParams(settings()))
            val bytes = runInterruptible { session.fetchMagnet(magnet,90,temp) }
                ?: throw IOException("Ожидание метаданных от участников раздачи")
            require(bytes.size in 1..maxMetadata && TorrentInfo(bytes).infoHash().toHex().equals(magnetHash(magnet),true)) {
                "Метаданные не совпадают с magnet-ссылкой"
            }
            bytes
        } finally { session.stop() }
    }

    // The session owns native handles. Stop and flush it before the importer opens verified files.
    suspend fun download(info: TorrentInfo, payload: File, audio: List<Track>,
                         pack: SettingsPack = settings(), peers: List<TcpEndpoint> = emptyList(),
                         progress: suspend (Long,Long,Int)->Unit) = withContext(Dispatchers.IO) {
        require(payload.isDirectory || payload.mkdirs()) { "Не удалось создать папку загрузки" }
        val total = audio.sumOf { it.size }
        val remaining = audio.sumOf { (it.size - File(payload,it.path).length()).coerceAtLeast(0) }
        require(payload.usableSpace >= requiredSpace(total,remaining)) { "Недостаточно места для загрузки и импорта книги" }
        val priorities = Array(info.numFiles()) { Priority.IGNORE }
        audio.forEach { priorities[it.index] = Priority.DEFAULT }
        val session = SessionManager()
        try {
            session.start(SessionParams(pack))
            session.download(info,payload,null,priorities,peers,torrent_flags_t())
            var lastDone = -1L
            var lastChange = SystemClock.elapsedRealtime()
            while (true) {
                currentCoroutineContext().ensureActive()
                val status = session.find(info.infoHash())?.status(true)
                if (status != null) {
                    require(!status.errorCode().isError) { "Ошибка загрузки: " + status.errorCode().message }
                    val done = status.totalWantedDone()
                    if (done != lastDone) { lastDone = done; lastChange = SystemClock.elapsedRealtime() }
                    progress(done,total,status.numPeers())
                    if (status.isFinished && done == total && status.totalWanted() == total) break
                }
                if (SystemClock.elapsedRealtime()-lastChange > 180000) throw IOException("Участники раздачи пока не передают данные")
                delay(1200)
            }
        } finally { session.stop() }
    }
}
