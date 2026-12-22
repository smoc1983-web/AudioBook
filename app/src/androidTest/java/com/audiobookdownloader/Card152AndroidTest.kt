package com.audiobookdownloader

import android.content.Intent
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class Card152AndroidTest {
    @get:Rule val compose=createComposeRule()
    private val context=InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun headerAndShareForAllEditions() {
        var index by mutableIntStateOf(0)
        var plays=0
        val page="https://author.today/work/17"
        compose.setContent {
            val density=LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density,1.45f)) {
                Column(Modifier.width(310.dp)) {
                    val title="Путь строителя $index"
                    val ref=BookRef(title,if(index%2==0)page else "","")
                    val local=if(index<2)null else LibraryBook(title,context.cacheDir,emptyList())
                    AbCardHeader(ref,local,abTheme(2),BookDisplay(title),"Автор",ref.url,"Серия",21,
                        index<2,false,true,{plays++},{})
                }
            }
        }
        repeat(4) { n ->
            compose.runOnIdle { index=n }
            compose.onNodeWithText("Поделиться карточкой").assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithText("Слушать").assertIsDisplayed().performClick()
            if(n<2) compose.onNodeWithText("Скачать").assertIsDisplayed()
            else compose.onNodeWithText("Скачать").assertDoesNotExist()
            val title="Путь строителя $n"
            val intent=cardIntent(title,"Автор",if(n%2==0)page else "")
            assertEquals(Intent.ACTION_SEND,intent.action)
            assertEquals(setOf(Intent.EXTRA_TEXT),intent.extras!!.keySet())
            assertEquals("$title\nАвтор"+if(n%2==0)"\n$page" else "",intent.getStringExtra(Intent.EXTRA_TEXT))
        }
        compose.runOnIdle { assertEquals(4,plays) }
    }

    @Test fun recentEditionIgnoresOldTitleCoverAndKeepsLocalFiles() {
        val prefs=context.getSharedPreferences("history_card_test",0)
        val title="Книга"
        val ref=BookRef(title,"https://m.knigavuhe.org/book/example/","cover")
        val local=LibraryBook(title,context.cacheDir,listOf(File(context.cacheDir,"one.mp3")),editionId=ref.editionId)
        try {
            prefs.edit().clear().putString(bookUrlKey(title),ref.url)
                .putString(bookCoverKey(title),"wrong").putString(coverSlot(ref.editionId),ref.cover).apply()
            assertEquals(ref,recentBook(prefs,title,listOf(local)).ref)
            addListeningHistory(prefs,title,ref.editionId,true)
            prefs.edit().putString(coverSlot(ref.editionId),"").apply()
            val online=recentBook(prefs,title,listOf(local))
            assertNull(online.local)
            assertEquals("",online.ref.cover)
            addListeningHistory(prefs,title,ref.editionId,false)
            assertEquals(local,recentBook(prefs,title,listOf(local)).local)
        } finally { prefs.edit().clear().apply() }
    }

    @Test fun switchingEditionsKeepsOnlySelectedImage() {
        val dir=File(context.cacheDir,"audiobook-covers-v2").apply { mkdirs() }
        val colors=listOf(android.graphics.Color.RED,android.graphics.Color.BLUE)
        val urls=colors.indices.map { "https://example.org/cover-152-$it.jpg" }
        val files=urls.map { url ->
            File(dir,java.security.MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 255) })
        }
        try {
            files.forEachIndexed { i,f ->
                val bitmap=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(colors[i])
                f.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            }
            var selection by mutableIntStateOf(0)
            compose.setContent {
                val n=selection
                val title=if(n==0)"Срыв" else "Девятиэтажка"
                val ref=BookRef(title,"https://example.org/books/$n",urls.getOrNull(n).orEmpty())
                AbCover(title,null,ref,abTheme(2),Modifier.size(100.dp),describe=false,strictEdition=true)
            }
            fun verify(n:Int) {
                val title=if(n==0)"Срыв" else "Девятиэтажка"
                compose.waitUntil(5000) { compose.onAllNodesWithContentDescription("Обложка: $title").fetchSemanticsNodes().isNotEmpty() }
                val image=compose.onNodeWithContentDescription("Обложка: $title").captureToImage().toPixelMap()
                assertEquals(colors[n],image[image.width/2,image.height/2].toArgb())
            }
            verify(0)
            compose.runOnIdle { selection=1 }
            verify(1)
            repeat(8) { selection=it%2 }
            verify(1)
            compose.runOnIdle { selection=2 }
            compose.onNodeWithContentDescription("Обложка: Девятиэтажка").assertDoesNotExist()
            runBlocking {
                val path=files.first().absolutePath
                assertNotNull(AbCoverStore.load(context,"local152","",path,"","",128))
                assertNull(AbCoverStore.load(context,coverSlot("none"),"",path,"","",128,strictEdition=true))
            }
        } finally { files.forEach { it.delete() } }
    }
}
