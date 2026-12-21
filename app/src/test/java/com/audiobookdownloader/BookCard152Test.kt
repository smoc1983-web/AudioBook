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
}
