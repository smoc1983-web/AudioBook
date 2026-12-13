package com.audiobookdownloader

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NovaListeningFeaturesTest {
    @get:Rule val compose=createComposeRule()
    private val prefs=ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("nova-listening-test",0)

    @Test fun customizedToolsSurviveMandatoryBackupAndRestore() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val name = "tool-backup-" + java.util.UUID.randomUUID()
        val root = java.io.File(app.cacheDir,name).apply { mkdirs() }
        val c = object : android.content.ContextWrapper(app) {
            override fun getFilesDir() = root
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(key: String, mode: Int) = app.getSharedPreferences(name + key,mode)
        }
        val settings = c.getSharedPreferences("audiobook_downloader",0)
        val layout = "BOOKMARKS,-CHAPTERS,QUEUE,TIMER,SPEED"
        val file = java.io.File(root,"manual.zip")
        val uri = android.net.Uri.fromFile(file)
        try {
            settings.edit().putString(AbListeningFeatures.TOOLS,layout)
                .putBoolean(AbListeningFeatures.MAIN_SEEK, false).putInt("book_progress_position_Test",4321).commit()
            AutomaticProgressBackups.beforeInstall(c)
            val snapshot = AutomaticProgressBackups.snapshots(c).single { it.beforeUpdate }
            assertTrue(snapshot.valid)
            assertEquals(layout,LibraryBackup.inspect(c,android.net.Uri.fromFile(snapshot.file)).values[AbListeningFeatures.TOOLS])
            LibraryBackup.export(c,uri,emptyList(),false) {}
            val preview = LibraryBackup.inspect(c,uri)
            settings.edit().remove(AbListeningFeatures.TOOLS).remove(AbListeningFeatures.MAIN_SEEK).commit()
            LibraryBackup.restore(c,uri,null,preview) {}
            assertEquals(layout,AbListeningFeatures.storedTools(settings))
            assertFalse(settings.getBoolean(AbListeningFeatures.MAIN_SEEK, true))
            assertEquals(4321,settings.getInt("book_progress_position_Test",0))

            val manifest = LibraryBackup.manifest(c,emptyList(),false)
            val tool = manifest.getJSONObject("values").getJSONObject(AbListeningFeatures.TOOLS)
            tool.put("type","boolean").put("value",false)
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                zip.putNextEntry(java.util.zip.ZipEntry("audiobook.json"))
                zip.write(manifest.toString().encodeToByteArray()); zip.closeEntry()
            }
            LibraryBackup.restore(c,uri,null,LibraryBackup.inspect(c,uri)) {}
            assertEquals(AbListeningFeatures.defaults(),AbListeningFeatures.parseTools(AbListeningFeatures.storedTools(settings)))
        } finally {
            settings.edit().clear().commit()
            AutomaticProgressBackups.preferences(c).edit().clear().commit()
            root.deleteRecursively()
        }
    }

    @Test fun panelPersistsVisibilityOrderAndRestore() {
        prefs.edit().clear().commit()
        try {
            compose.setContent { Column { AbPlayerToolSettings(prefs,abTheme(2)) } }
            compose.onNodeWithContentDescription("Показывать: Главы").performClick()
            compose.onNodeWithContentDescription("Выше: Закладки").performClick()
            compose.onNodeWithContentDescription("Показывать прошедшее время главы").performClick()
            val saved=AbListeningFeatures.parseTools(prefs.getString(AbListeningFeatures.TOOLS,null))
            assertEquals(AbListeningFeatures.Tool.BOOKMARKS,saved.first().tool)
            assertFalse(saved[1].visible)
            assertFalse(prefs.getBoolean(AbListeningFeatures.ELAPSED,true))
            compose.onNodeWithText("Вернуть порядок и кнопки").performClick()
            assertEquals(AbListeningFeatures.defaults(),AbListeningFeatures.parseTools(prefs.getString(AbListeningFeatures.TOOLS,null)))
        } finally {prefs.edit().clear().commit()}
    }

    @Test fun chapterSeekPreviewsPositionAndCommitsOnceOnRelease() {
        val state = androidx.compose.runtime.mutableStateOf(ServicePlaybackState(
            bookTitle = "Тест перемотки", tracks = listOf(ServiceTrack("Глава", "/1.mp3")),
            trackIndex = 0, positionMs = 10000, durationMs = 60000))
        val seeks = mutableListOf<Long>()
        compose.setContent {
            AbChapterSeekBar(state.value, abTheme(2), showElapsed = true) { seeks.add(it) }
        }
        val bar = compose.onNodeWithContentDescription("Позиция воспроизведения в главе")
        bar.assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText(formatMillis(60000)).assertIsDisplayed()
        bar.performTouchInput {
            down(centerLeft)
            moveTo(center * 0.5f)
            moveTo(center)
        }
        compose.runOnIdle { assertTrue(seeks.isEmpty()) }
        bar.performTouchInput { up() }
        compose.runOnIdle {
            assertEquals(1, seeks.size)
            assertTrue(seeks.single() in 25000L..35000L)
        }
        bar.performTouchInput { click(androidx.compose.ui.geometry.Offset(width * 0.75f, center.y)) }
        compose.runOnIdle {
            assertEquals(2, seeks.size)
            assertTrue(seeks.last() in 42000L..48000L)
            state.value = state.value.copy(durationMs = 0)
        }
        bar.assertIsNotEnabled()
    }

    @Test fun remainingTimesUsePlaybackSpeedAndCanBeHiddenSeparately(){
        prefs.edit().clear().commit()
        try {
            val state=ServicePlaybackState(bookTitle="Тест времени",
                tracks=listOf(ServiceTrack("Глава 1","/test/1.mp3",60000),ServiceTrack("Глава 2","/test/2.mp3",120000)),
                trackIndex=0,positionMs=20000,durationMs=60000,speed=2f)
            compose.setContent{Column{
                AbPlayerProgress(state,emptyMap(),prefs,abTheme(2),resolveDurations=false, onSeek = {})
                AbPlayerProgressSettings(prefs,abTheme(2))
            }}
            compose.onNodeWithText("До конца главы: 0:20").assertIsDisplayed()
            compose.onNodeWithText("До конца книги: 1:20").assertIsDisplayed()
            compose.onNodeWithContentDescription("Показывать время до конца главы").performClick()
            compose.onNodeWithText("До конца главы: 0:20").assertDoesNotExist()
            compose.onNodeWithText("До конца книги: 1:20").assertIsDisplayed()
            compose.onNodeWithContentDescription("Показывать время и прогресс книги").performClick()
            compose.onNodeWithText("До конца книги: 1:20").assertDoesNotExist()
            val bar = compose.onNodeWithContentDescription("Позиция воспроизведения в главе")
            val toggle = compose.onNodeWithContentDescription("Перемотка на главном экране")
            bar.assertIsDisplayed()
            toggle.assertIsOn().performClick()
            bar.assertDoesNotExist()
            assertFalse(prefs.getBoolean(AbListeningFeatures.MAIN_SEEK, true))
            toggle.assertIsOff().performClick()
            bar.assertIsDisplayed()
            assertEquals(AbPlayerProgressVisibility(false, false, true), AbPlayerProgressVisibility.read(prefs))
            compose.onNodeWithContentDescription("Показывать время до конца главы").performClick()
            compose.onNodeWithText("До конца главы: 0:20").assertIsDisplayed()
            compose.onNodeWithText("До конца книги: 1:20").assertDoesNotExist()
        }finally{prefs.edit().clear().commit()}
    }

    @Test fun shelfCoverStackOpensShelfAsOneAction() {
        val shelf=Shelf("Моя полка",listOf(BookRef("Первая книга","",""),BookRef("Вторая книга","","")))
        var opened=0
        compose.setContent { AbLibraryShelfStack(shelf,abTheme(2),false){ opened++ } }
        compose.onNodeWithText("Моя полка").performClick()
        compose.runOnIdle { assertEquals(1,opened) }
        compose.onNodeWithContentDescription("Описание: Первая книга").assertDoesNotExist()
    }

    @Test fun otherSourceMustMatchWorkAndNarrator() {
        val ref=BookRef("Книга 3","https://bookinfo.net/author/test/book-3","")
        val lookup=NarrationLookup(ref,"Василий Автор",SearchEditionIdentity.voiceKey(ref.title,"Иван Чтец"))
        val other=BookLink(ref.title,"https://knigoblud.club/another",author="Автор Василий",narrator="Иван Чтец")
        assertEquals(other.url,lookup.match(prefs,other)?.url)
        assertNull(lookup.match(prefs,other.copy(url=ref.url)))
        assertNull(lookup.match(prefs,other.copy(title="Книга 4")))
        assertNull(lookup.match(prefs,other.copy(narrator="Иной Чтец")))
    }

    @Test fun completedEditionDoesNotHideAnotherNarration() {
        val picked=BookRef("Тестовая книга","https://bookinfo.net/author/test/book-3","")
        val other=picked.copy(url="https://knigoblud.club/another")
        val tracks=listOf(ServiceTrack("Глава", "/test/01.mp3", 90000,picked.editionId))
        try {
            StableProgress.save(prefs,picked.title,tracks,0,12000)
            assertTrue(AbListeningFeatures.started(prefs,picked,null,ServicePlaybackState()))
            assertFalse(AbListeningFeatures.started(prefs,other,null,ServicePlaybackState()))
            StableProgress.completed(prefs,picked.title,tracks)
            assertTrue(AbListeningFeatures.completed(prefs,picked))
            assertFalse(AbListeningFeatures.completed(prefs,other))
            assertFalse(AbListeningFeatures.started(prefs,picked,null,ServicePlaybackState()))
        } finally {prefs.edit().clear().commit()}
    }
}
