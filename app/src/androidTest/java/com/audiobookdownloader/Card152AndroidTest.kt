package com.audiobookdownloader

import android.content.Intent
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
                        true,false,true,{plays++},{})
                }
            }
        }
        repeat(4) { n ->
            compose.runOnIdle { index=n }
            compose.onNodeWithText("Поделиться карточкой").assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithText("Слушать").assertIsDisplayed().performClick()
            compose.onNodeWithText("Скачать").assertIsDisplayed()
            val title="Путь строителя $n"
            val intent=cardIntent(title,"Автор",if(n%2==0)page else "")
            assertEquals(Intent.ACTION_SEND,intent.action)
            assertEquals(setOf(Intent.EXTRA_TEXT),intent.extras!!.keySet())
            assertEquals("$title\nАвтор"+if(n%2==0)"\n$page" else "",intent.getStringExtra(Intent.EXTRA_TEXT))
        }
        compose.runOnIdle { assertEquals(4,plays) }
    }

    @Test fun onlineNeverInheritsSavedImageAndLocalKeepsIt() {
        val file=File(context.cacheDir,"test-card152.jpg")
        file.outputStream().use { Bitmap.createBitmap(256,256,Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG,90,it) }
        try {
            runBlocking {
                val path=file.absolutePath
                assertNotNull(AbCoverStore.load(context,"local152","",path,"","",128))
                for(key in listOf("one","two","one","none")) {
                    assertNull(AbCoverStore.load(context,coverSlot(key),"",path,"","",128,strictEdition=true))
                }
            }
        } finally { file.delete() }
    }
}
