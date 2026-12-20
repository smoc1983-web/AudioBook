package com.audiobookdownloader

import org.junit.Assert.*
import org.junit.Test

class AbCardAndImportTest {
    @Test fun shareOnlyCanonicalPublicBookRoutes() {
        for (page in listOf("https://bookinfo.net/fantasy/author/stone-1",
            "https://knigoblud.club/11111111-1111-1111-1111-111111111111",
            "https://audiokniga-online.ru/123-book.html", "https://author.today/work/17",
            "https://www.litres.ru/audiobook/author/book-123/")) {
            assertEquals("Книга\n$page", publicBookCard("Книга", page))
        }
    }

    @Test fun localFilesAudioAndSignedAddressesCannotBeShared() {
        val page = "https://bookinfo.net/fantasy/author/stone-1"
        for (address in listOf("file:///sdcard/book", "/storage/emulated/0", "content://books/file",
            "https://bookinfo.net/api/audio/track", "https://bookinfo.net@other.test/a/b/c",
            "https://knigoblud.club/genre/test", page + ".mp3", page + "?token=private", page + "#t=5",
            page.replace("bookinfo.net", "other.test"), page.replace("author", ".."))) {
            assertNull(address, publicBookCard("Книга", address))
        }
        assertNull(publicBookCard("/storage/secret", page))
        assertNull(publicBookCard("Книга\nhttps://private.test", page))
    }

    @Test fun selectOneEditionWithoutOverwritingOtherLocalPositions() {
        val ids = listOf("edition-one", "edition-two")
        assertEquals(listOf("edition-two"), selectedPositions(ids, setOf("edition-two")) { it })
        assertEquals(ids, selectedPositions(ids, ids.toSet()) { it })
        for (invalid in listOf(emptySet(), setOf("other"), setOf("edition-one", "old"))) {
            assertTrue(runCatching { selectedPositions(ids, invalid) { it } }.isFailure)
        }
    }
}
