package com.audiobookdownloader

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.libtorrent4j.*
import org.libtorrent4j.swig.settings_pack

@RunWith(AndroidJUnit4::class)
@androidx.test.filters.SdkSuppress(minSdkVersion=28)
class TorrentEngineTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun localSettings(): SettingsPack = TorrentEngine.settings().listenInterfaces("127.0.0.1:0").apply {
        for (setting in listOf(settings_pack.bool_types.enable_dht,settings_pack.bool_types.enable_lsd,
            settings_pack.bool_types.enable_upnp,settings_pack.bool_types.enable_natpmp))
            setBoolean(setting.swigValue(),false)
        setBoolean(settings_pack.bool_types.allow_multiple_connections_per_ip.swigValue(),true)
    }

    private fun wav(): ByteArray {
        val size = 65536 - 44
        val b = ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(size+36).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        repeat(size/2) { b.putShort(if(it%16 < 8) 2400 else -2400) }
        return b.array()
    }

    private fun metadata(name: String, audio: ByteArray, text: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        fun emit(s: String) = out.write(s.encodeToByteArray())
        emit("d4:infod5:filesld6:lengthi" + audio.size + "e4:pathl9:track.waveed6:lengthi" + text.size +
            "e4:pathl8:note.pdfeee4:name" + name.length + ":" + name + "12:piece lengthi16384e6:pieces")
        val data = audio + text
        val hash = MessageDigest.getInstance("SHA-1")
        val pieces = ByteArrayOutputStream()
        for (offset in data.indices step 16384) {
            hash.update(data,offset,minOf(16384,data.size-offset))
            pieces.write(hash.digest())
        }
        emit(pieces.size().toString()+":")
        pieces.writeTo(out)
        emit("7:privatei1eee")
        return out.toByteArray()
    }

    @Test fun largeCycleGroupsFilesAndChecksSpaceWithoutEightGibLimit() {
        val audio=(1..9).flatMap { book -> (1..25).map { chapter ->
            TorrentEngine.Track((book-1)*25+chapter,"Cycle/Book $book/$chapter.mp3",45_000_000L)
        }}
        val groups=TorrentEngine.groups("Cycle",audio)
        assertEquals(9,groups.size)
        assertEquals((1..9).map{"Book $it"},groups.map{it.title})
        assertEquals(audio.size,groups.sumOf{it.tracks.size})
        assertEquals(25,groups.first().tracks.size)
        assertTrue(audio.sumOf{it.size}>SharedAudioRules.MAX_BOOK)
        assertEquals(audio.sumOf{it.size}*2+TorrentEngine.spaceReserve,TorrentEngine.requiredSpace(audio.sumOf{it.size},audio.sumOf{it.size}))
        assertEquals(1,TorrentEngine.groups("Single book",audio.take(25)).size)
        val paths=(1..5000).map{"Book/$it.mp3"}.toSet()
        assertTrue(TorrentJobs.selectionKey("a".repeat(40),paths).isNotBlank())
        assertTrue(runCatching{TorrentJobs.selectionKey("a".repeat(40),paths+"Book/5001.mp3")}.isFailure)
    }

    @Test fun largeTorrentManifestRoundTripsAndEditionsPersist() {
        val records=(0 until 129).map { i ->
            ImportedAudioFile(SharedAudioRules.filename(i,"Глава","mp3",true),"Chapter $i",80_000_000L,ChapterIdentity.hash("chapter $i"))
        }
        val digest=SharedAudioRules.bundle(records.map{it.sha},true)
        val book=ImportedAudioBook(digest,"Large book",records)
        assertEquals(book,SharedAudioStore.decode(SharedAudioStore.encode(book),digest))
        val root=File(context.cacheDir,"qa-editions-"+UUID.randomUUID()).apply{mkdirs()}
        try {
            val editions=listOf(TorrentJobs.Edition("Book 1",book.edition),TorrentJobs.Edition("Book 2","other"))
            TorrentJobs.saveEditions(root,editions)
            assertEquals(editions,TorrentJobs.editions(root))
        }finally{root.deleteRecursively()}
    }

    @Test fun torrentSearchHistoryIsIndependentAndDeduplicated() {
        val name="qa-torrent-history-"+UUID.randomUUID()
        val prefs=context.getSharedPreferences(name,0)
        try {
            AbQueryHistory.add(prefs,"Книга 1")
            AbQueryHistory.add(prefs,"Книга 2")
            AbQueryHistory.add(prefs,"книга 1")
            assertEquals(listOf("книга 1","Книга 2"),AbQueryHistory.read(prefs))
            assertEquals(listOf("Книга 2"),AbQueryHistory.suggestions(AbQueryHistory.read(prefs),"2"))
            AbQueryHistory.clear(prefs)
            assertTrue(AbQueryHistory.read(prefs).isEmpty())
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun ownSwarmDownloadsAudioImportsItAndPlaysIt() = runBlocking {
        val name = "bt-" + UUID.randomUUID()
        val wave = wav()
        val note = ByteArray(17000) { 42 }
        val info = TorrentInfo(metadata(name,wave,note))
        val root = TorrentJobs.folder(context,info.infoHash().toHex().lowercase())
        val payload = File(root,"payload")
        val seedDir = File(context.cacheDir,name)
        val seedBook = File(seedDir,name).apply { mkdirs() }
        File(seedBook,"track.wav").writeBytes(wave)
        File(seedBook,"note.pdf").writeBytes(note)
        val seed = SessionManager()
        var published: File? = null
        try {
            val tracks = TorrentEngine.tracks(info,payload)
            assertEquals(listOf(name+"/track.wav"),tracks.map { it.path })
            seed.start(SessionParams(localSettings()))
            seed.download(info,seedDir)
            withTimeout(45000) {
                while(seed.find(info.infoHash())?.status(true)?.isSeeding != true || seed.swig().listen_port() <= 0) delay(200)
            }
            val peer = TcpEndpoint("127.0.0.1",seed.swig().listen_port())
            withTimeout(90000) { TorrentEngine.download(info,payload,tracks,localSettings(),listOf(peer)) { _,_,_ -> } }
            val file = File(payload,tracks.single().path)
            assertArrayEquals(wave,file.readBytes())
            assertFalse(File(payload,name+"/note.pdf").exists())
            val input = SharedAudioInput(Uri.EMPTY,file.name,file.length(),file)
            val imported = SharedAudioStore.import(context,listOf(input),name,SharedImportCancellation()) { _,_-> }
            val library = SharedAudioStore.library(context).single { it.editionId == imported.book.edition }
            published = library.folder
            val exportRoot = File(context.cacheDir,"deletion-documents").apply { mkdirs() }
            val tree = android.provider.DocumentsContract.buildTreeDocumentUri(fixtureAuthority(context),"root")
            val exported = File(exportRoot,SharedAudioRules.label(library.title))
            try {
                assertTrue(TorrentFileExport.copy(withTestDocuments(context),imported.book.edition,tree).isNotBlank())
                assertArrayEquals(wave,exported.listFiles()!!.single().readBytes())
                assertTrue(library.files.single().isFile)
            } finally { exported.deleteRecursively() }
            val groups=listOf(TorrentEngine.BookGroup("missing",tracks),TorrentEngine.BookGroup(name,tracks))
            val saved=TorrentJobs.Edition(name,imported.book.edition,1)
            TorrentJobs.saveEditions(root,listOf(saved))
            assertEquals(setOf(1),TorrentJobs.completedGroups(context,root,groups).keys)
            TorrentJobs.saveEditions(root,listOf(saved.copy(slot=-1)))
            assertEquals(setOf(0),TorrentJobs.completedGroups(context,root,groups).keys)
            assertFalse(SharedAudioStore.completeForTracks(context,library,listOf(tracks.single().copy(size=1))))
            val player = MediaPlayer()
            try {
                player.setDataSource(File(library.folder,imported.book.files.single().name).absolutePath)
                player.prepare()
                assertTrue(player.duration > 1000)
                player.start()
                assertTrue(player.isPlaying)
            } finally { player.release() }
        } finally { seed.stop(); root.deleteRecursively(); seedDir.deleteRecursively(); published?.deleteRecursively() }
        Unit
    }

    @Test fun queuedJobRechecksSavedPayloadAndPublishesOneEdition() = runBlocking {
        val name = "resume-" + UUID.randomUUID()
        val wave = wav().also { it[44] = 3 }
        val bytes = metadata(name,wave,ByteArray(17000))
        val hash = TorrentInfo(bytes).infoHash().toHex().lowercase()
        val dir = TorrentJobs.folder(context,hash)
        val saved = File(dir,"payload/$name/track.wav")
        check(saved.parentFile!!.mkdirs())
        saved.writeBytes(wave)
        TorrentJobs.atomic(File(dir,"book.torrent"),bytes)
        val magnet = "magnet:?xt=urn:btih:$hash"
        val wm = androidx.work.WorkManager.getInstance(context)
        val screen = androidx.test.core.app.ActivityScenario.launch(TorrentActivity::class.java)
        var published: File? = null
        try {
            TorrentJobs.add(context,name,magnet,"",null,false)
            val job = TorrentJobs.read(dir)
            val result = withTimeout(90000) {
                wm.getWorkInfoByIdFlow(job.workId).filterNotNull().first { it.state.isFinished }
            }
            assertEquals(result.outputData.getString("status"),androidx.work.WorkInfo.State.SUCCEEDED,result.state)
            val edition = result.outputData.getString("edition")
            val book = SharedAudioStore.library(context).single { it.editionId == edition }
            published = book.folder
            assertArrayEquals(wave,book.files.single().readBytes())
            assertFalse(File(dir,"payload").exists())
            TorrentJobs.add(context,name,magnet,"",null,false)
            assertEquals(job.workId,TorrentJobs.read(dir).workId)
            TorrentJobs.remove(context,job)
            assertTrue(book.files.single().isFile)
        } finally { screen.close(); dir.deleteRecursively(); published?.deleteRecursively() }
        Unit
    }

    @Test fun selectedFileDoesNotIncludeOtherAudioInSameTorrent() {
        // Use the same bencoded fixture with a second audio extension and equal path length.
        val raw = metadata("Book",wav(),ByteArray(17000)).toString(Charsets.ISO_8859_1)
            .replace("note.pdf","note.wav").toByteArray(Charsets.ISO_8859_1)
        val info = TorrentInfo(raw)
        val payload = File(context.cacheDir,"two-audio-selection")
        val first = setOf("Book/track.wav")
        val second = setOf("Book/note.wav")
        assertEquals(2,TorrentEngine.tracks(info,payload).size)
        assertEquals(first,TorrentEngine.tracks(info,payload,first).map { it.path }.toSet())
        assertEquals(second,TorrentEngine.tracks(info,payload,second).map { it.path }.toSet())
        val hash = info.infoHash().toHex().lowercase()
        assertNotEquals(TorrentJobs.selectionKey(hash,first),TorrentJobs.selectionKey(hash,second))
    }

    @Test fun selectionKeysAndExactAudioPathsAreStable() {
        val info = TorrentInfo(metadata("Book",wav(),ByteArray(17000)))
        val hash = info.infoHash().toHex().lowercase()
        val chosen = setOf("Book/track.wav")
        val key = TorrentJobs.selectionKey(hash,chosen)
        assertNotEquals(hash,key)
        assertEquals(key,TorrentJobs.selectionKey(hash,chosen))
        assertEquals(chosen,TorrentEngine.tracks(info,File(context.cacheDir,"selection"),chosen).map { it.path }.toSet())
        assertTrue(runCatching { TorrentEngine.tracks(info,File(context.cacheDir,"selection"),setOf("Book/note.pdf")) }.isFailure)
        assertTrue(runCatching { TorrentJobs.selectionKey(hash,setOf("../track.wav")) }.isFailure)
    }

    @Test fun rutorCoverUsesDetailImageAndRejectsBranding() {
        val page = "https://rutor.info/torrent/42/book"
        val html = """<img src="/logo.png"><table id="details"><tr><td><img src="/avatar.png"><img data-src="//images.example.org/cover.jpg" src="/placeholder.png"></td></tr></table>"""
        assertEquals("https://images.example.org/cover.jpg",RutorCatalog.coverFromPage(html,page))
        assertEquals("",RutorCatalog.coverFromPage("<img src='/logo.png'>",page))
        val alternatives="""<div id="description"><img data-lazy-src="https://images.example.org/one.jpg"><a href="https://images.example.org/two.png">image</a></div>"""
        assertEquals(listOf("https://images.example.org/one.jpg","https://images.example.org/two.png"),RutorCatalog.coverCandidates(alternatives,page))
    }

    @Test fun repeatedPreviewReusesOnlyVerifiedTorrentBytes() = runBlocking {
        val raw=metadata("Book",wav(),ByteArray(17000))
        val book=RutorBook("Book","magnet:?xt=urn:btih:"+TorrentInfo(raw).infoHash().toHex(),"42","2 MB","5")
        var requests=0
        val cache=RutorMetadataCache { requests++; raw }
        val wrong=book.copy(magnet="magnet:?xt=urn:btih:"+"0".repeat(40))
        assertTrue(runCatching { cache.files(wrong) }.isFailure)
        assertNull(cache.verifiedBytes(wrong.magnet))
        assertEquals(cache.files(book),cache.files(book))
        assertArrayEquals(raw,cache.verifiedBytes(book.magnet))
        assertEquals(2,requests)
    }

    @Test fun previewReadsAllRealFilesAndChecksTheSelectedHash() {
        val raw = metadata("Book",wav(),ByteArray(17000))
        val hash = TorrentInfo(raw).infoHash().toHex()
        assertEquals(listOf(TorrentEntry("Book/track.wav",65536),TorrentEntry("Book/note.pdf",17000)),
            RutorCatalog.filesFromMetadata("magnet:?xt=urn:btih:$hash",raw))
        assertTrue(runCatching { RutorCatalog.filesFromMetadata("magnet:?xt=urn:btih:"+"0".repeat(40),raw) }.isFailure)
    }

    @Test fun mixedRutorListFiltersTextAndPreservesMagnetIdentity() {
        val hash = "a".repeat(40)
        fun row(id: Int, title: String) = "<tr class='gai'><td><a href='magnet:?xt=urn:btih:$hash'>M</a>" +
            "<a href='/torrent/$id/book'>$title</a></td><td>12 MB</td><td><span class='green'>3</span></td></tr>"
        val books = RutorCatalog.parse("<div id='index'><table>" + row(1,"Печатное издание PDF") +
            row(2,"Книга MP3") + "</table></div>")
        assertEquals("2",books.single().torrentId)
        assertEquals("3",books.single().seeds)
        assertEquals(hash,TorrentEngine.magnetHash(books.single().magnet))
        assertEquals("ff".repeat(20),TorrentEngine.magnetHash("magnet:?xt=urn:btih:"+"7".repeat(32)))
        assertTrue(runCatching { TorrentJobs.checkedPayload(context,File(context.filesDir,"unrelated.wav")) }.isFailure)
        assertTrue(runCatching { TorrentEngine.readMetadata(ByteArray(TorrentEngine.maxMetadata+1).inputStream()) }.isFailure)
    }
}
