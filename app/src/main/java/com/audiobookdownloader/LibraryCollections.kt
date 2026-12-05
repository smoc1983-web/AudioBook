package com.audiobookdownloader

import org.json.JSONArray
import org.json.JSONObject

@androidx.compose.runtime.Immutable
data class BookRef @JvmOverloads constructor(
    val title: String,
    val url: String,
    val cover: String,
    val localEditionId:String=""
) {
    val editionId:String by lazy(LazyThreadSafetyMode.PUBLICATION){if(url.isBlank())localEditionId else ChapterIdentity.edition(title,url)}
    val bookId:String by lazy(LazyThreadSafetyMode.PUBLICATION){if(editionId.isBlank())"" else LibraryRecordRules.bookId(editionId)}
}

data class Shelf(
    val name: String,
    val books: List<BookRef>
)

internal fun bookRefIdentity(ref:BookRef)=if(ref.bookId.isBlank())"legacy:"+ChapterIdentity.hash(ref.title) else "entry:"+ref.bookId

/** Persistence for favorites, collections and listening queue; keeps the legacy wire format. */
internal object LibraryCollections {
    fun bookRefToJson(
        ref: BookRef
    ): JSONObject {
        return JSONObject()
            .put("t", ref.title)
            .put("u", ref.url)
            .put("c", ref.cover).apply { if(ref.url.isBlank() && ref.localEditionId.isNotBlank())put("e",ref.localEditionId) }
    }

    fun bookRefFromJson(
        item: JSONObject
    ): BookRef? {

        val title =
            item.optString("t", "")

        if (title.isBlank()) return null

        return BookRef(
            title,
            item.optString("u", ""),
            item.optString("c", ""),
            item.optString("e").takeIf{it.matches(Regex("e2-[0-9a-f]{64}"))}.orEmpty()
        )
    }

    fun loadBookRefs(
        prefs: android.content.SharedPreferences,
        key: String
    ): List<BookRef> {

        return try {

            val array =
                JSONArray(
                    prefs.getString(key, "[]") ?: "[]"
                )

            (0 until array.length()).mapNotNull {
                array.optJSONObject(it)?.let { item ->
                    bookRefFromJson(item)
                }
            }

        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveBookRefs(
        prefs: android.content.SharedPreferences,
        key: String,
        list: List<BookRef>
    ) {

        val array = JSONArray()

        list.forEach {
            array.put(bookRefToJson(it))
        }

        prefs.edit()
            .putString(key, array.toString())
            .apply()
    }

    fun toggleFavorite(
        prefs: android.content.SharedPreferences,
        ref: BookRef
    ): Boolean {

        val old =
            loadBookRefs(prefs, FAVORITES_KEY)

        return if (old.any { bookRefIdentity(it)==bookRefIdentity(ref) }) {

            saveBookRefs(
                prefs,
                FAVORITES_KEY,
                old.filter { bookRefIdentity(it)!=bookRefIdentity(ref) }
            )

            false

        } else {

            saveBookRefs(
                prefs,
                FAVORITES_KEY,
                listOf(ref) + old
            )

            true
        }
    }

    internal const val VERIFIED_SHELVES="shelves_verified_v1"
    const val SHELF_WARNING="shelves_recovery_notice"

    internal fun decodeShelves(raw:String):List<Shelf> {
        val tokens=org.json.JSONTokener(raw)
        val rows=tokens.nextValue() as? JSONArray ?: error("Неверный список коллекций")
        require(tokens.nextClean()=='\u0000')
        return (0 until rows.length()).map {index->
            val row=rows.getJSONObject(index)
            val name=row.get("n") as String
            require(name.isNotBlank())
            val books=row.getJSONArray("b")
            Shelf(name,(0 until books.length()).map {i->
                val book=books.getJSONObject(i)
                require(book.get("t") is String && book.getString("t").isNotBlank())
                for(field in listOf("u","c","e"))require(!book.has(field) || book.get(field) is String)
                requireNotNull(bookRefFromJson(book))
            })
        }
    }

    private fun readShelves(prefs:android.content.SharedPreferences,key:String,default:String?):List<Shelf>? =
        runCatching {prefs.getString(key,default)?.let(::decodeShelves)}.getOrNull()

    fun loadShelves(prefs:android.content.SharedPreferences):List<Shelf> {
        readShelves(prefs,SHELVES_KEY,"[]")?.let{return it}
        readShelves(prefs,VERIFIED_SHELVES,null)?.let{return it}
        // Older versions showed readable rows in partially damaged collections without rewriting them.
        return runCatching {
            val rows=JSONArray(prefs.getString(SHELVES_KEY,"[]"))
            (0 until rows.length()).mapNotNull {i->
                val row=rows.optJSONObject(i) ?: return@mapNotNull null
                val name=row.optString("n").takeIf{it.isNotBlank()} ?: return@mapNotNull null
                val books=row.optJSONArray("b") ?: JSONArray()
                Shelf(name,(0 until books.length()).mapNotNull{j->books.optJSONObject(j)?.let(::bookRefFromJson)})
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized fun saveShelves(prefs:android.content.SharedPreferences,shelves:List<Shelf>):Boolean {
        if(readShelves(prefs,SHELVES_KEY,"[]")==null) {
            prefs.edit().putString(SHELF_WARNING,"Коллекции повреждены. Исходная запись сохранена. Восстановите коллекции из резервной копии.").apply()
            return false
        }
        val rows=JSONArray()
        shelves.forEach {shelf->
            val books=JSONArray()
            shelf.books.forEach{books.put(bookRefToJson(it))}
            rows.put(JSONObject().put("n",shelf.name).put("b",books))
        }
        val raw=rows.toString()
        return prefs.edit().putString(SHELVES_KEY,raw).putString(VERIFIED_SHELVES,raw).remove(SHELF_WARNING).commit()
    }

    internal fun restoredShelves(edit:android.content.SharedPreferences.Editor,raw:String) {
        edit.putString(VERIFIED_SHELVES,raw).remove(SHELF_WARNING)
    }

    fun createShelf(
        prefs: android.content.SharedPreferences,
        rawName: String,
        firstBook: BookRef? = null
    ): Boolean {

        val name =
            rawName.trim()

        val old =
            loadShelves(prefs)

        if (
            name.isBlank() ||
            old.any { it.name.equals(name, ignoreCase = true) }
        ) {
            return false
        }

        return saveShelves(
            prefs,
            old + Shelf(
                name,
                if (firstBook != null) {
                    listOf(firstBook)
                } else {
                    emptyList()
                }
            )
        )

    }

    fun renameShelf(
        prefs: android.content.SharedPreferences,
        oldName: String,
        rawNewName: String
    ): Boolean {

        val newName =
            rawNewName.trim()

        val old =
            loadShelves(prefs)

        if (
            newName.isBlank() ||
            old.any {
                it.name != oldName &&
                    it.name.equals(newName, ignoreCase = true)
            }
        ) {
            return false
        }

        return saveShelves(
            prefs,
            old.map {
                if (it.name == oldName) {
                    it.copy(name = newName)
                } else {
                    it
                }
            }
        )

    }

    fun deleteShelf(
        prefs: android.content.SharedPreferences,
        name: String
    ) {

        saveShelves(
            prefs,
            loadShelves(prefs).filter {
                it.name != name
            }
        )
    }

    fun toggleShelfBook(
        prefs: android.content.SharedPreferences,
        shelfName: String,
        ref: BookRef
    ) {

        saveShelves(
            prefs,
            loadShelves(prefs).map { shelf ->

                if (shelf.name != shelfName) {
                    shelf
                } else if (shelf.books.any { bookRefIdentity(it)==bookRefIdentity(ref) }) {
                    shelf.copy(
                        books = shelf.books.filter {
                            bookRefIdentity(it)!=bookRefIdentity(ref)
                        }
                    )
                } else {
                    shelf.copy(books = shelf.books + ref)
                }
            }
        )
    }

    fun loadQueue(
        prefs: android.content.SharedPreferences
    ): List<String> {

        return try {

            val array =
                JSONArray(
                    prefs.getString(QUEUE_KEY, "[]") ?: "[]"
                )

            (0 until array.length())
                .map { array.optString(it, "") }
                .filter { it.isNotBlank() }

        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveQueue(
        prefs: android.content.SharedPreferences,
        queue: List<String>
    ) {

        val array = JSONArray()

        queue.forEach {
            array.put(it)
        }

        prefs.edit()
            .putString(QUEUE_KEY, array.toString())
            .apply()
    }
}
