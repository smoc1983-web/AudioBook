package com.audiobookdownloader

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.*

@RunWith(AndroidJUnit4::class)
class LibraryExperienceTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private val prefs get()=context.getSharedPreferences("audiobook_downloader",0)
    private fun temp(ext:String)=File(context.cacheDir,"experience-"+UUID.randomUUID()+ext)
    @Test fun backupRoundTripPreservesCollectionsProgressTypesAndOmitsCredentials() {
        val title="Резервный отель";val book=BookRef(title,"https://bookinfo.net/author/book","")
        val old=prefs.all
        val archive=temp(".zip")
        try {
            saveShelves(prefs,listOf(Shelf("Тест",listOf(book))))
            prefs.edit().putInt(bookProgressTrackKey(title),4).putInt(bookProgressPositionKey(title),12345)
                .putFloat("appearance_text_scale",1.3f).putLong("book_cover_revision_"+safeFileName(title),1234567890123L).putString("github_token","must-not-export").putString("download_job_123","private-job").commit()
            LibraryBackup.export(context,Uri.fromFile(archive),emptyList(),false){}
            val saved=LibraryBackup.inspect(context,Uri.fromFile(archive));assertFalse(saved.values.containsKey("github_token"));assertFalse(saved.values.containsKey("download_job_123"))
            prefs.edit().putInt(bookProgressTrackKey(title),0).putString(SHELVES_KEY,"[]").commit()
            LibraryBackup.restore(context,Uri.fromFile(archive),null,saved){}
            assertEquals(4,prefs.getInt(bookProgressTrackKey(title),-1));assertEquals(12345,prefs.getInt(bookProgressPositionKey(title),-1));assertEquals(1.3f,prefs.getFloat("appearance_text_scale",0f))
            assertEquals(1234567890123L,prefs.getLong("book_cover_revision_"+safeFileName(title),0L))
            assertEquals(title,loadShelves(prefs).first().books.first().title)
            assertEquals("must-not-export",prefs.getString("github_token",""))
        } finally {archive.delete();restorePrefs(old)}
    }
    private fun restorePrefs(old:Map<String,*>) {
        val e=prefs.edit().clear();for((k,v)in old)when(v){is String->e.putString(k,v);is Int->e.putInt(k,v);is Long->e.putLong(k,v);is Float->e.putFloat(k,v);is Boolean->e.putBoolean(k,v);is Set<*>->e.putStringSet(k,v.filterIsInstance<String>().toSet())};e.commit()
    }
    private fun zip(manifest:JSONObject,name:String?=null,bytes:ByteArray=byteArrayOf()):File {
        val file=temp(".zip");ZipOutputStream(file.outputStream()).use{z->z.putNextEntry(ZipEntry("audiobook.json"));z.write(manifest.toString().toByteArray());z.closeEntry();if(name!=null){z.putNextEntry(ZipEntry(name));z.write(bytes);z.closeEntry()}};return file
    }
    @Test fun invalidBackupDoesNotChangeExistingProgress() {
        val before=prefs.all
        val doc=LibraryBackup.manifest(context,emptyList(),false);doc.getJSONObject("values").put("appearance_dim",JSONObject().put("type","string").put("value","broken"))
        val archive=zip(doc)
        try{try{LibraryBackup.inspect(context,Uri.fromFile(archive));fail("Invalid types accepted")}catch(_:IllegalArgumentException){};assertEquals(before,prefs.all)}finally{archive.delete()}
    }
    @Test fun hostileZipPathsAreRejected() {
        for(name in listOf("../audio/book/01.mp3","audio/../01.mp3","audio/book/../../01.mp3","audio/book/a\\b.mp3","audio/book/evil.apk","/audio/book/01.mp3"))assertFalse(name,LibraryBackup.safeEntry(name))
        assertTrue(LibraryBackup.safeEntry("audio/Отель/01.mp3"))
    }
    @Test fun audioRestoreUsesRealDocumentsProviderAndNeverOverwritesExistingChapters() {
        val context = withTestDocuments(this.context)
        val old=prefs.all;val name="restore-"+UUID.randomUUID();val chapter=byteArrayOf(4,8,15,16,23,42)
        val source=temp(".audio").apply{mkdirs()}
        val book=LibraryBook(name,source,listOf(File(source,"01.mp3").apply{writeBytes(chapter)}))
        val archive=temp(".zip");val tree=DocumentsContract.buildTreeDocumentUri(fixtureAuthority(context),"root")
        val target=File(context.cacheDir,"deletion-documents/$name")
        try {
            LibraryBackup.export(this.context,Uri.fromFile(archive),listOf(book),true){}
            val preview=LibraryBackup.inspect(context,Uri.fromFile(archive));assertEquals(1,preview.chapters)
            LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){}
            assertArrayEquals(chapter,File(target,"01.mp3").readBytes())
            File(target,"01.mp3").writeText("existing")
            LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){}
            assertEquals("existing",File(target,"01.mp3").readText());assertEquals(2,target.listFiles()!!.size)
            val restored=target.listFiles()!!.single{it.name!="01.mp3"};assertArrayEquals(chapter,restored.readBytes())
            LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){}
            assertEquals("Repeated conflict restore must be idempotent",2,target.listFiles()!!.size)
            // Wrong content with exactly the same length must also be preserved separately.
            restored.delete();File(target,"01.mp3").writeBytes(ByteArray(chapter.size){99})
            LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){}
            assertEquals(2,target.listFiles()!!.size);assertArrayEquals(ByteArray(chapter.size){99},File(target,"01.mp3").readBytes())
        }finally{source.deleteRecursively();archive.delete();target.deleteRecursively();restorePrefs(old)}
    }
    @Test fun queueKeepsTwoBooksWithIdenticalChapterNamesAndPersistsPause() {
        val a="Очередь А "+UUID.randomUUID();val b="Очередь Б "+UUID.randomUUID();val t=AudioTrack("Глава 1",120,"https://example.invalid/chapter.mp3")
        try {
            AbPersistentDownloads.pause(context,a,true);AbPersistentDownloads.pause(context,b,true)
            AbPersistentDownloads.enqueue(context,a,listOf(t));AbPersistentDownloads.enqueue(context,b,listOf(t));AbPersistentDownloads.enqueue(context,a,listOf(t))
            val rows=AbPersistentDownloads.entries(context).filter{it.book==a||it.book==b};assertEquals(2,rows.size);assertNotEquals(rows[0].key,rows[1].key)
            AbPersistentDownloads.restore(context);assertTrue(AbPersistentDownloads.paused(context,a));assertEquals("queued",AbPersistentDownloads.entries(context).first{it.book==a}.state)
            AbPersistentDownloads.cancelBook(context,a);assertEquals("cancelled",AbPersistentDownloads.entries(context).first{it.book==a}.state);assertEquals("queued",AbPersistentDownloads.entries(context).first{it.book==b}.state)
        } finally {AbPersistentDownloads.cancelBook(context,a);AbPersistentDownloads.cancelBook(context,b);AbPersistentDownloads.clearCompleted(context)}
    }
    @Test fun invalidBatchCannotLeaveAHalfAcceptedCollection() {
        val book="Atomic queue "+UUID.randomUUID();val before=AbPersistentDownloads.entries(context)
        val valid=AbDownloadEdition(BookRef(book,"",""),listOf(AudioTrack("1",60,"https://example.invalid/one.mp3")),false)
        val invalid=AbDownloadEdition(BookRef("Fragment "+UUID.randomUUID(),"",""),listOf(AudioTrack("2",60,"https://example.invalid/two.mp3")),true)
        try{AbPersistentDownloads.enqueueBatch(context,listOf(valid,invalid));fail("Partial batch accepted")}catch(_:IllegalArgumentException){}
        assertEquals(before,AbPersistentDownloads.entries(context))
    }
    @Test fun missingAudioDoesNotReplaceSettings() {
        val context = withTestDocuments(this.context)
        val before=prefs.all;val doc=LibraryBackup.manifest(context,emptyList(),false).put("chapters",1).put("audioBytes",6).put("files",org.json.JSONArray().put(JSONObject().put("name","audio/missing/01.mp3").put("size",6)))
        val archive=zip(doc);val tree=DocumentsContract.buildTreeDocumentUri(fixtureAuthority(context),"root")
        try {
            val preview=LibraryBackup.inspect(context,Uri.fromFile(archive))
            try{LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){};fail("Incomplete backup accepted")}catch(_:IllegalArgumentException){}
            assertEquals(before,prefs.all)
        }finally{archive.delete()}
    }
    @Test fun malformedCollectionCannotReplaceExistingShelves() {
        val before=prefs.all;val doc=LibraryBackup.manifest(context,emptyList(),false)
        doc.getJSONObject("values").put(SHELVES_KEY,JSONObject().put("type","string").put("value","[{\"n\":\"Bad\",\"b\":[{\"t\":\"\"}]}]"))
        val archive=zip(doc)
        try{try{LibraryBackup.inspect(context,Uri.fromFile(archive));fail("Malformed shelves accepted")}catch(_:IllegalArgumentException){};assertEquals(before,prefs.all)}finally{archive.delete()}
    }
    @Test(timeout=30000) fun readabilityControlsWorkWithLargeTextAndResetWithoutChangingBooks() {
        val p=context.getSharedPreferences("readability-ui-test",0);p.edit().clear().putString(SHELVES_KEY,"[]").commit()
        compose.setContent {
            val density=androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density,density.fontScale*1.5f)) {
                androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())){AbReadabilityPanel(p,abTheme(10))}
            }
        }
        compose.onNodeWithText("115%").performScrollTo().performClick();compose.onNodeWithText("115%").assertIsSelected();assertEquals(1.15f,p.getFloat("appearance_text_scale",0f))
        compose.onNodeWithText("20%").performScrollTo().performClick();assertEquals(.2f,p.getFloat("appearance_dim",0f))
        compose.onNodeWithText("65%").performScrollTo().performClick();assertEquals(.65f,p.getFloat("appearance_card_opacity",0f))
        compose.onNodeWithText("Сбросить настройки читаемости").performScrollTo().performClick()
        assertFalse(p.contains("appearance_dim"));assertFalse(p.contains("appearance_text_scale"));assertEquals("[]",p.getString(SHELVES_KEY,""));p.edit().clear().commit()
    }
    @androidx.test.filters.SdkSuppress(minSdkVersion=29)
    @Test(timeout=90000) fun realAndroidDownloadSurvivesQueueReloadAndCancelPreservesFinishedFile() {
        val title="Network queue "+UUID.randomUUID();val audio=ByteArray(44+44100)
        val previousWifi=prefs.getBoolean("experience_wifi_only",false)
        prefs.edit().putBoolean("experience_wifi_only",true).commit()
        java.nio.ByteBuffer.wrap(audio).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(audio.size-8).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(1).putInt(22050).putInt(44100).putShort(2).putShort(16)
            put("data".toByteArray()).putInt(audio.size-44)
        }
        val server=java.net.ServerSocket(0,10,java.net.InetAddress.getByName("127.0.0.1"));val serving=java.util.concurrent.atomic.AtomicBoolean(true)
        val thread=Thread {
            while(serving.get())try{server.accept().use{client->
                client.soTimeout=10000;val input=client.getInputStream().bufferedReader();while(true){val line=input.readLine()?:break;if(line.isEmpty())break}
                val out=client.getOutputStream();out.write(("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: "+audio.size+"\r\nConnection: close\r\n\r\n").toByteArray());out.write(audio);out.flush()
            }}catch(_:Exception){if(!serving.get())break}
        }.apply{isDaemon=true;start()}
        val dm=context.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager
        val source="http://127.0.0.1:"+server.localPort+"/one.mp3";var job=0L
        try {
            AbPersistentDownloads.pause(context,title,true)
            AbPersistentDownloads.enqueue(context,title,listOf(AudioTrack("01",1,source)))
            assertEquals("queued",AbPersistentDownloads.entries(context).first{it.book==title}.state)
            AbPersistentDownloads.restore(context)
            AbPersistentDownloads.pause(context,title,false)
            runBlocking {
                kotlinx.coroutines.withTimeout(60000){
                    while(true){AbPersistentDownloads.pump(context);val row=AbPersistentDownloads.entries(context).first{it.book==title};job=row.job
                        if(row.state=="error")fail(row.error)
                        if(row.state=="complete")break
                        kotlinx.coroutines.delay(400)
                    }
                }
            }
            assertTrue(job>0);val uri=dm.getUriForDownloadedFile(job);assertNotNull(uri)
            assertArrayEquals(audio,context.contentResolver.openInputStream(uri)!!.use{it.readBytes()})
            AbPersistentDownloads.restore(context);AbPersistentDownloads.cancelBook(context,title);AbPersistentDownloads.clearCompleted(context)
            assertArrayEquals(audio,context.contentResolver.openInputStream(uri)!!.use{it.readBytes()})
        }finally {
            prefs.edit().putBoolean("experience_wifi_only",previousWifi).commit()
            serving.set(false);server.close();thread.join(1000)
            AbPersistentDownloads.cancelBook(context,title)
            if(job>0)dm.remove(job)
            AbPersistentDownloads.clearCompleted(context)
        }
    }
    @Test fun truncatedChapterCannotBeRestoredAsACompleteBackup() {
        val context = withTestDocuments(this.context)
        val before=prefs.all;val name="short-"+UUID.randomUUID()
        val path="audio/$name/01.mp3"
        val doc=LibraryBackup.manifest(context,emptyList(),false).put("chapters",1).put("audioBytes",100)
            .put("files",org.json.JSONArray().put(JSONObject().put("name",path).put("size",100)))
        val archive=zip(doc,path,byteArrayOf(1,2,3));val tree=DocumentsContract.buildTreeDocumentUri(fixtureAuthority(context),"root")
        val folder=File(context.cacheDir,"deletion-documents/$name")
        try{
            val preview=LibraryBackup.inspect(context,Uri.fromFile(archive))
            try{LibraryBackup.restore(context,Uri.fromFile(archive),tree,preview){};fail("Truncated chapter restored")}catch(_:IllegalArgumentException){}
            assertFalse(File(folder,"01.mp3").exists());assertTrue(folder.listFiles().orEmpty().isEmpty());assertEquals(before,prefs.all)
        }finally{archive.delete();folder.deleteRecursively()}
    }
    @Test fun flatThemeHasStableIdAndNoWallpaper() {val t=abTheme(10);assertTrue(t.flat);assertEquals(0,t.image);assertEquals(10,t.id);assertTrue(t.text!=t.background)}
    @Test(timeout=30000) fun compactShelfCanCollapseAndKeepsNamedActions() {
        val prefs=context.getSharedPreferences("compact-shelf-test",0);prefs.edit().clear().putBoolean("experience_collection_list",true).commit()
        var opens=0
        compose.setContent{AbCollectionShelf(Shelf("Короткая полка",listOf(BookRef("Книга","",""))),emptyList(),prefs,0,abTheme(10),{opens++},{},{},{},{},{})}
        val menu=compose.onNodeWithContentDescription("Меню коллекции: Короткая полка")
        menu.performClick()
        compose.onNodeWithText("Свернуть коллекцию").performClick()
        compose.onNodeWithText("Книга").assertDoesNotExist()
        assertEquals(0,opens)
        menu.performClick()
        compose.onNodeWithText("Развернуть коллекцию").performClick()
        compose.onNodeWithText("Книга").assertIsDisplayed()
        prefs.edit().clear().commit()
    }

    @Test fun preUpdateAcceptsUnknownDurationAndReportsInvalidCollectionWithoutDeletingCopy(){
        val dir=temp("-backup-sentinel").apply{mkdirs()}
        val fixture=object:android.content.ContextWrapper(context){
            override fun getFilesDir()=dir
            override fun getSharedPreferences(name:String,mode:Int)=context.getSharedPreferences(dir.name+name,mode)
        }
        val p=fixture.getSharedPreferences("audiobook_downloader",0)
        val title="QA backup private title"
        try{
            p.edit().putInt("book_duration_"+safeFileName(title),-1)
                .putInt("book_chapter_duration_qa",-1)
                .putInt(bookProgressPositionKey(title),54321).commit()
            assertTrue(LibraryCollections.saveShelves(p,listOf(Shelf("Полка",listOf(BookRef(title,"",""))))))
            AutomaticProgressBackups.beforeInstall(fixture)
            val snapshot=AutomaticProgressBackups.snapshots(fixture).single()
            assertTrue(snapshot.valid)
            assertEquals(-1,LibraryBackup.inspect(fixture,Uri.fromFile(snapshot.file)).values["book_duration_"+safeFileName(title)])
            assertEquals("успешно",AutomaticProgressBackups.updateDiagnostic(fixture))
            p.edit().putString(SHELVES_KEY,"[broken").commit()
            val before=p.all
            try{AutomaticProgressBackups.beforeInstall(fixture);fail("Invalid shelves accepted")}
            catch(error:AutomaticProgressBackups.UpdateBackupFailure){
                assertTrue(error.message.orEmpty().contains("коллекции"))
                assertFalse(error.message.orEmpty().contains(title))
            }
            assertEquals("коллекции",AutomaticProgressBackups.updateDiagnostic(fixture))
            assertEquals(before,p.all)
            assertEquals(snapshot.file,AutomaticProgressBackups.snapshots(fixture).single().file)
        }finally{
            p.edit().clear().commit()
            AutomaticProgressBackups.preferences(fixture).edit().clear().commit()
            dir.deleteRecursively()
        }
    }

    @Test fun preUpdateCopySurvivesCorruptCollectionAndRestoresWithoutScheduledBackups(){
        val title="Проверка обновления"
        val dir=temp("-snapshots").apply{mkdirs()}
        val fixture=object:android.content.ContextWrapper(context){
            override fun getFilesDir()=dir
            override fun getSharedPreferences(name:String,mode:Int)=context.getSharedPreferences(dir.name+name,mode)
        }
        val p=fixture.getSharedPreferences("audiobook_downloader",0)
        val shelves=listOf(Shelf("Полка",listOf(BookRef(title,"",""))))
        try {
            assertFalse(AutomaticProgressBackups.enabled(fixture))
            assertTrue(LibraryCollections.saveShelves(p,shelves))
            p.edit().putInt(bookProgressPositionKey(title),54321).putBoolean(AbListeningFeatures.LIBRARY_FILTERS,false)
                .putStringSet("search_enabled_sources",setOf("А","Б")).putInt("download_parallel_chapters",2).commit()
            AutomaticProgressBackups.beforeInstall(fixture)
            val snapshot=AutomaticProgressBackups.snapshots(fixture).single()
            assertTrue(snapshot.valid && snapshot.beforeUpdate)
            p.edit().putString(SHELVES_KEY,"[broken").putInt(bookProgressPositionKey(title),1).commit()
            assertEquals(shelves,loadShelves(p))
            assertFalse(createShelf(p,"Другая"))
            assertEquals("[broken",p.getString(SHELVES_KEY,null))
            try {AutomaticProgressBackups.beforeInstall(fixture);fail("Corrupt collection replaced a good snapshot")}
            catch(expected:AutomaticProgressBackups.UpdateBackupFailure){}
            assertEquals(snapshot.file,AutomaticProgressBackups.snapshots(fixture).single().file)
            val uri=Uri.fromFile(snapshot.file)
            val preview=LibraryBackup.inspect(fixture,uri)
            p.edit().remove("search_enabled_sources").remove("download_parallel_chapters").commit()
            LibraryBackup.restore(fixture,uri,null,preview){}
            assertEquals(shelves,loadShelves(p))
            assertEquals(54321,p.getInt(bookProgressPositionKey(title),0))
            assertEquals(setOf("А","Б"),p.getStringSet("search_enabled_sources",null))
            assertEquals(2,p.getInt("download_parallel_chapters",0))
            assertFalse(p.contains(LibraryCollections.SHELF_WARNING))
        } finally {p.edit().clear().commit();AutomaticProgressBackups.preferences(fixture).edit().clear().commit();dir.deleteRecursively()}
    }

    @Test fun statisticsIgnoreSeeksStallsAndTruncatedStreams(){
        val meter=ListeningMeter()
        assertEquals(0L,meter.sample(1000,0,2f))
        assertEquals(500L,meter.sample(1500,1000,2f))
        assertEquals(0L,meter.sample(2000,1000,2f))
        assertEquals(0L,meter.sample(2500,9500,2f))
        assertFalse(meter.reachedEnd(2500,10000))
        meter.reset()
        assertEquals(0L,meter.sample(9000,9500,1f))
        assertEquals(500L,meter.sample(9500,10000,1f))
        assertTrue(meter.reachedEnd(9500,10000))
        assertFalse(meter.reachedEnd(12500,10000))
        meter.reset()
        assertFalse(meter.reachedEnd(9501,10000))
    }

    @Test fun statisticsSplitAcrossNewYearAndRankOnlyHeardBooks(){
        val p=context.getSharedPreferences("statistics-fixture",0)
        val c=java.util.Calendar.getInstance().apply{clear();set(2026,0,1,0,0,1)}
        val url="https://example.invalid/test-edition"
        try {
            val title="Проверка статистики"
            abRememberCatalog(p,BookLink(title,url,author="Автор",genres=listOf("Роман")))
            val stats=ListeningStatistics(p)
            stats.add(title,ChapterIdentity.edition(title,url),3000,c.timeInMillis)
            stats.flush(finished=true)
            stats.flush(finished=true)
            val s=listeningSummary(p,c)
            assertEquals(1000L,s.today);assertEquals(1000L,s.month);assertEquals(1000L,s.year)
            assertEquals(1,s.finished);assertEquals(listOf("Автор" to 3000L),s.authors)
            assertEquals(listOf("Роман" to 3000L),s.genres)
            c.add(java.util.Calendar.DATE,-1)
            assertEquals(2000L,listeningSummary(p,c).year)
        } finally {p.edit().clear().commit()}
    }

    @Test(timeout=30000) fun batchDeletionWaitsForConfirmationAndRetriesOnlyRemainingBooks(){
        val refs=listOf("Первая","Вторая","Третья").map{BookRef(it,"","")}
        val books=refs.map{ref->val folder=File(context.cacheDir,ref.title);LibraryBook(ref.title,folder,listOf(File(folder,"01.mp3")))}
        val calls=mutableListOf<String>()
        var failOnce=true
        compose.setContent {
            AbLibraryBatchSelection(refs,books,abTheme(2),{fail("Unexpected download")}){book,done->
                calls.add(book.title)
                val success=book.title!="Вторая" || !failOnce
                if(!success)failOnce=false
                done(success,if(success)"" else "Повторите")
            }
        }
        compose.onNodeWithText("Выбрать книги").performClick()
        compose.onNodeWithText("Первая").performClick()
        compose.onNodeWithText("Вторая").performClick()
        compose.onNodeWithText("Удалить файлы · 2").performClick()
        compose.runOnIdle{assertTrue(calls.isEmpty())}
        compose.onNodeWithText("Подтвердить удаление").performClick()
        compose.onNodeWithText("Повторите").assertExists()
        compose.onNodeWithText("Подтвердить удаление").performClick()
        compose.runOnIdle{assertEquals(listOf("Первая","Вторая","Вторая"),calls)}
    }

    @Test fun coverQuotaEvictsOldestAndKeepsActiveDownloads(){
        val folder=File(context.cacheDir,"cover-quota-"+UUID.randomUUID()).apply{mkdirs()}
        try {
            val old=File(folder,"old")
            java.io.RandomAccessFile(old,"rw").use{it.setLength(CoverDiskQuota.LIMIT)}
            old.setLastModified(1L)
            val active=File(folder,"active.tmp").apply{writeText("in progress")}
            val stale=File(folder,"stale.tmp").apply{writeText("abandoned");setLastModified(1L)}
            val latest=File(folder,"new")
            CoverDiskQuota.publish(File(folder,"new.tmp").apply{writeText("original bytes")},latest)
            assertFalse(old.exists())
            assertFalse(stale.exists())
            assertTrue(active.exists())
            assertEquals("original bytes",latest.readText())
        } finally {folder.deleteRecursively()}
    }

    @Test fun libraryFiltersKeepTwoLocalEditionsAndTheirListeningStateSeparate(){
        val p=context.getSharedPreferences("library-filter-test",0)
        val title="Две озвучки"
        val first=bookRefFor(p,title,ChapterIdentity.edition(title,"urn:first"))
        val second=bookRefFor(p,title,ChapterIdentity.edition(title,"urn:second"))
        try {
            assertNotEquals(bookRefIdentity(first),bookRefIdentity(second))
            saveShelves(p,listOf(Shelf("Полка",listOf(first,second))))
            assertEquals(listOf(first,second),loadShelves(p).single().books)
            EditionMetadata.change(p,title,first.editionId){it.copy(completed=true)}
            assertTrue(libraryStatusMatches(4,p,first,null,ServicePlaybackState()))
            assertFalse(libraryStatusMatches(4,p,second,null,ServicePlaybackState()))
            assertTrue(libraryStatusMatches(2,p,first,null,ServicePlaybackState()))
            assertEquals(1f,AbBookProgress.forRef(p,first,null,ServicePlaybackState())!!.progress,0f)
        } finally { p.edit().clear().commit() }
    }

    @Test fun deviceStatusFollowsScannedChaptersAndDoesNotTreatListeningAsDownload(){
        val p=context.getSharedPreferences("device-status-fixture",0)
        val title="Device status "+UUID.randomUUID()
        val source="https://example.invalid/"+UUID.randomUUID()
        val edition=ChapterIdentity.edition(title,source)
        val folder=File(context.cacheDir,title)
        val chapters=listOf("Глава 1","Глава 2","Глава 3")
        val files=chapters.map{File(folder,"$it.mp3")}
        val local=LibraryBook(title,folder,files,editionId=edition)
        try{
            assertEquals(AbDeviceState.NONE,abDeviceStatus(p,null).state)
            assertEquals(AbDeviceState.NONE,abDeviceStatus(p,local.copy(files=emptyList())).state)
            assertEquals(AbDeviceState.LOCAL,abDeviceStatus(p,local).state)
            StableProgress.observe(p,title,chapters.mapIndexed{i,n->AudioTrack(n,60,"$source/$i.mp3")},true,edition,source)
            assertEquals(AbDeviceStatus(AbDeviceState.PARTIAL,1,3),abDeviceStatus(p,local.copy(files=files.take(1))))
            assertEquals(AbDeviceStatus(AbDeviceState.COMPLETE,3,3),abDeviceStatus(p,local))
            assertEquals(AbDeviceState.LOCAL,abDeviceStatus(p,local.copy(files=listOf(File(folder,"other.mp3")))).state)
            assertEquals(AbDeviceState.LOCAL,abDeviceStatus(p,local.copy(identityAmbiguous=true)).state)
            assertEquals(AbDeviceState.PARTIAL,abDeviceStatus(p,local.copy(files=files.dropLast(1))).state)
        }finally{p.edit().clear().commit()}
    }

    @Test(timeout=30000) fun bookRowAndPosterDisplayDeviceStatusAndUpdateAfterFileRemoval(){
        val title="Device badge "+UUID.randomUUID()
        val source="https://example.invalid/"+UUID.randomUUID()
        val edition=ChapterIdentity.edition(title,source)
        val folder=File(context.cacheDir,title)
        val chapters=listOf("01","02")
        val files=chapters.map{File(folder,"$it.mp3")}
        val book=LibraryBook(title,folder,files,editionId=edition)
        val ref=BookRef(title,source,"")
        var local by mutableStateOf<LibraryBook?>(book)
        try {
            StableProgress.observe(prefs,title,chapters.map{AudioTrack(it,60,"$source/$it.mp3")},true,edition,source)
            compose.setContent{
                CompositionLocalProvider(LocalAbDeviceStatus provides true){
                    androidx.compose.foundation.layout.Column(
                        androidx.compose.ui.Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())){
                        AbBookRow(ref,local,"",abTheme(2),onClick={},onMenu={})
                        AbPoster(ref,local,abTheme(2),null,androidx.compose.ui.Modifier.fillMaxSize()){}
                    }
                }
            }
            compose.onAllNodesWithText("✓ Скачано · 2/2",useUnmergedTree=true).assertCountEquals(2)
            compose.runOnIdle{local=book.copy(files=files.take(1))}
            compose.onAllNodesWithText("◐ Частично · 1/2",useUnmergedTree=true).assertCountEquals(2)
            compose.runOnIdle{local=null}
            compose.onAllNodesWithText("○ Не скачано",useUnmergedTree=true).assertCountEquals(2)
        }finally{prefs.edit().remove(EditionMetadata.PREFIX+edition).commit()}
    }

    @Test fun bookActionsFollowCollectionMembershipAndLocalFiles(){
        val p=context.getSharedPreferences("contextual-book-menu-test",0)
        val ref=BookRef("Книга","https://example.invalid/one","")
        val other=BookRef("Книга","https://example.invalid/two","")
        val folder=File(context.cacheDir,"contextual-menu-fixture")
        val book=LibraryBook(ref.title,folder,listOf(File(folder,"01.mp3")),editionId=ref.editionId)
        var selected by mutableStateOf(ref)
        var local by mutableStateOf<LibraryBook?>(null)
        var added=0
        var deleted=0
        try{
            saveShelves(p,listOf(Shelf("А",listOf(ref)),Shelf("Б",listOf(ref))))
            compose.setContent {
                androidx.compose.foundation.layout.Column{
                    AbBookCollectionActions(selected,p,abTheme(2),0){added++}
                    AbDeleteBookFilesAction(local,abTheme(2)){deleted++}
                }
            }
            compose.onNodeWithText("Добавить в коллекцию").assertDoesNotExist()
            compose.onNodeWithText("Удалить скачанные файлы").assertDoesNotExist()
            compose.onNodeWithText("Убрать из коллекции «А»").performClick()
            compose.onNodeWithText("Добавить в коллекцию").assertDoesNotExist()
            compose.onNodeWithText("Убрать из коллекции «Б»").performClick()
            compose.onNodeWithText("Добавить в коллекцию").performClick()
            assertEquals(1,added)
            assertTrue(loadShelves(p).all{it.books.isEmpty()})
            compose.runOnIdle{local=book}
            compose.onNodeWithText("Удалить скачанные файлы").performClick()
            assertEquals(1,deleted)
            compose.runOnIdle{local=book.copy(files=emptyList())}
            compose.onNodeWithText("Удалить скачанные файлы").assertDoesNotExist()
            compose.runOnIdle{
                saveShelves(p,listOf(Shelf("А",listOf(ref))))
                selected=other
                local=findDownloadedBook(listOf(book),other.title,other.editionId)
            }
            compose.onNodeWithText("Добавить в коллекцию").assertExists()
            compose.onNodeWithText("Убрать из коллекции «А»").assertDoesNotExist()
            compose.onNodeWithText("Удалить скачанные файлы").assertDoesNotExist()
        }finally{p.edit().clear().commit()}
    }
}
