package com.audiobookdownloader

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract as Docs
import kotlinx.coroutines.*
import java.io.IOException

/** User-authorized copy to a SAF folder; the playable library original is never removed. */
internal object TorrentFileExport {
    suspend fun copy(c: Context, edition: String, tree: Uri): String = withContext(Dispatchers.IO) {
        val book = SharedAudioStore.library(c).singleOrNull { it.editionId == edition }
            ?: throw IOException("Книга не найдена в библиотеке")
        val resolver = c.contentResolver
        val parent = Docs.buildDocumentUriUsingTree(tree,Docs.getTreeDocumentId(tree))
        val name = SharedAudioRules.label(book.title).ifBlank { "Аудиокнига" }
        val folder = Docs.createDocument(resolver,parent,Docs.Document.MIME_TYPE_DIR,name)
            ?: throw IOException("Не удалось создать папку книги")
        val created = mutableListOf<Uri>()
        try {
            for(file in book.files) {
                currentCoroutineContext().ensureActive()
                val expected = file.length()
                require(file.isFile && expected > 0) { "Глава недоступна" }
                val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                    ?: "application/octet-stream"
                val target = Docs.createDocument(resolver,folder,mime,file.name)
                    ?: throw IOException("Не удалось создать файл главы")
                created += target
                val count = file.inputStream().use { input ->
                    requireNotNull(resolver.openOutputStream(target,"w")) { "Нет доступа к папке" }.use { output ->
                        val buffer = ByteArray(65536)
                        var total = 0L
                        while(true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if(n < 0) break
                            output.write(buffer,0,n)
                            total += n
                        }
                        total
                    }
                }
                check(count == expected) { "Глава скопирована не полностью" }
            }
            val id = Docs.getDocumentId(folder)
            if(folder.authority == "com.android.externalstorage.documents" && id.startsWith("primary:"))
                "Внутренняя память/" + id.substringAfter(':')
            else id
        } catch(error: Throwable) {
            created.asReversed().forEach { runCatching { Docs.deleteDocument(resolver,it) } }
            runCatching { Docs.deleteDocument(resolver,folder) }
            throw error
        }
    }
}
