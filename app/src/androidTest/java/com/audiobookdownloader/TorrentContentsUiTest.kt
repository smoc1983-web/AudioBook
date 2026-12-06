package com.audiobookdownloader

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class TorrentContentsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun resultExpandsRetriesAndCollapsesWithoutStartingAudio() {
        val book = RutorBook("Найденная книга","magnet:?xt=urn:btih:"+"a".repeat(40),"42","2 MB","5")
        val response = CompletableDeferred<List<TorrentEntry>>()
        var calls = 0
        var downloads = 0
        var selection = emptySet<String>()
        compose.setContent {
            var expanded by remember { mutableStateOf(false) }
            var tryNumber by remember { mutableIntStateOf(0) }
            val contents = rememberTorrentContents(if(expanded) book else null,tryNumber) {
                calls++
                if (calls == 1) throw java.io.IOException("Источник недоступен")
                response.await()
            }
            TorrentResultCard(book,expanded,contents,abTheme(10),true,
                { expanded = !expanded },{ tryNumber++ },{ downloads++ },{ _, paths -> selection = paths })
        }
        compose.runOnIdle { assertEquals(0,calls) }
        compose.onNodeWithText(book.name).performClick()
        compose.onNodeWithText("Источник недоступен").assertExists()
        compose.onNodeWithText("Повторить просмотр").performClick()
        compose.onNodeWithText("Получение списка файлов…").assertExists()
        response.complete(listOf(TorrentEntry("Книга/01.mp3",1024),TorrentEntry("Книга/обложка.jpg",256)))
        compose.onNodeWithText("Файлов в раздаче: 2").assertExists()
        compose.onNodeWithText("Папка: Книга").assertExists()
        compose.onNodeWithText("Скачать папку: Книга").performClick()
        compose.runOnIdle { assertEquals(setOf("Книга/01.mp3"),selection) }
        compose.onNodeWithText("Папка: Книга").performClick()
        compose.onNodeWithText("01.mp3 · ",substring=true).assertExists()
        compose.onNodeWithText("обложка.jpg",substring=true).assertExists()
        compose.onNodeWithText("Скачать файл: 01.mp3").performClick()
        compose.runOnIdle { assertEquals(setOf("Книга/01.mp3"),selection) }
        compose.onNodeWithText(book.name).performClick()
        compose.onNodeWithText("Скачать файл: 01.mp3").assertDoesNotExist()
        compose.runOnIdle { assertEquals(0,downloads); assertEquals(2,calls) }
        compose.onNodeWithText("Скачать аудио").performClick()
        compose.runOnIdle { assertEquals(1,downloads) }
    }
}

@androidx.test.filters.SdkSuppress(minSdkVersion=28)
class TorrentAppearanceTest {
    @get:Rule val compose = createAndroidComposeRule<TorrentActivity>()

    @Test fun activityUsesSelectedGraphiteBackdrop() {
        val prefs = compose.activity.getSharedPreferences("audiobook_downloader",Context.MODE_PRIVATE)
        val old = prefs.all
        try {
            prefs.edit().putInt("glass_theme",10).remove("custom_background_uri").remove("appearance_dim").commit()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Rutor · BitTorrent").assertIsDisplayed()
            compose.onNodeWithText("Внимание: скачивание с Rutor работает только через VPN.").assertIsDisplayed()
            val pixels = compose.onRoot().captureToImage().toPixelMap()
            assertEquals(abTheme(10).background.toArgb(),pixels[2,pixels.height/2].toArgb())
        } finally {
            val edit = prefs.edit()
            for(key in listOf("glass_theme","custom_background_uri","appearance_dim")) {
                when(val value = old[key]) {
                    is Int -> edit.putInt(key,value)
                    is Float -> edit.putFloat(key,value)
                    is String -> edit.putString(key,value)
                    else -> edit.remove(key)
                }
            }
            edit.commit()
        }
    }
}
