package com.audiobookdownloader

import org.junit.Assert.*
import org.junit.Test

class BookCard152Test {
    @Test fun shareCurrentBookWithAndWithoutLink() {
        val page="https://author.today/work/17"
        for (title in listOf("Девятиэтажка","Путь строителя 4")) {
            assertEquals("$title\nАвтор\n$page",bookCardText(title,"Автор",page))
            assertEquals("$title\nАвтор",bookCardText(title,"Автор",""))
            assertEquals(title,bookCardText(title,"","https://author.today/work/17?token=x"))
            assertEquals(title,bookCardText(title,"/private","file:///sdcard/book.mp3"))
        }
    }

    @Test fun selectedEditionWinsAndEmptyStaysEmpty() {
        assertEquals("selected",editionCover("selected","other"))
        assertEquals("page",editionCover("","page"))
        assertEquals("",editionCover("",""))
        assertNotEquals(coverSlot("one"),coverSlot("two"))
    }

    @Test fun shareRegisteredEditionPagesOnly() {
        for (page in listOf("https://m.knigavuhe.org/book/nevskijj-prospekt-4/",
                "https://uknig.com/books/718702", "https://akniga.org/gogol-nikolay-shinel-4",
                "https://audioknigivse.ru/fantasy/123-book.html")) {
            assertEquals("Книга\nАвтор\n$page",bookCardText("Книга","Автор",page))
        }
        val host="https://m.knigavuhe.org"
        for(path in listOf("/book/a.mp3","/book/a%2Fb","/book/a?token=x","/book/a#private",
            "/author/a/","/book/../","/book/audio.m3u8","/book/a/track")) {
            assertNull(publicBookCard("Книга",host+path))
        }
        assertEquals("Книга\nИсточник: Книга в Ухе",bookCardText("Книга","",host+"/book/a?token=x"))
        assertEquals("Книга",bookCardText("Книга","",host+".invalid/book/a"))
    }
}
