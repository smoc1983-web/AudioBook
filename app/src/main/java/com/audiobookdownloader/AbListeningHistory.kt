package com.audiobookdownloader

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import android.annotation.SuppressLint

@SuppressLint("SetJavaScriptEnabled")
/*
 * =============================================================
 * ИСТОРИЯ ПРОСЛУШИВАНИЯ
 * =============================================================
 */

fun bookProgressTrackKey(
    bookTitle: String
): String {
    return "book_progress_track_" +
        safeFileName(bookTitle)
}

fun bookProgressPositionKey(
    bookTitle: String
): String {
    return "book_progress_position_" +
        safeFileName(bookTitle)
}

/*
 * =============================================================
 * ЗАКЛАДКИ
 * =============================================================
 */

/*
 * Попадает ли час в окно расписания. Окно может переходить
 * через полночь (например, 22 -> 6).
 */
fun isHourInWindow(
    hour: Int,
    from: Int,
    to: Int
): Boolean {

    return if (from == to) {
        true
    } else if (from < to) {
        hour in from until to
    } else {
        hour >= from || hour < to
    }
}

private fun historyKey(title:String)="recent_edition_"+ChapterIdentity.hash(title)

internal data class RecentBook(val ref:BookRef,val local:LibraryBook?)

internal fun recentBook(prefs:android.content.SharedPreferences,title:String,books:List<LibraryBook>):RecentBook {
    val saved=prefs.getString(historyKey(title),"").orEmpty()
    val ref=bookRefFor(prefs,title,saved.substringAfter(':',""))
    val slot=coverSlot(ref.editionId)
    // 4.2.152 already wrote per-edition covers, but history still contained titles only.
    val online=saved.startsWith("online:") || (saved.isBlank() && ref.url.isNotBlank() && prefs.contains(slot))
    val local=if(online)null else abFindLocal(books,title,ref.editionId)
    if(local!=null)return RecentBook(ref,local)
    return RecentBook(ref.copy(cover=prefs.getString(slot,"").orEmpty()),null)
}

fun addListeningHistory(
    prefs: android.content.SharedPreferences,
    bookTitle: String,
    editionId:String="",
    online:Boolean=false
) {
    if (bookTitle.isBlank()) return

    val old =
        prefs.getString(
            "listening_history",
            ""
        ) ?: ""

    val items =
        old.split("|||")
            .map { it.trim() }
            .filter {
                it.isNotBlank() &&
                it != bookTitle
            }
            .toMutableList()

    items.add(0, bookTitle)

    val editor=prefs.edit()
    while (items.size > 5) {
        editor.remove(historyKey(items.removeAt(items.lastIndex)))
    }
    editor.putString(historyKey(bookTitle),(if(online)"online:" else "local:")+editionId)
        .putString(
            "listening_history",
            items.joinToString("|||")
        )
        .apply()
}

fun getListeningHistory(
    prefs: android.content.SharedPreferences
): List<String> {
    return (
        prefs.getString(
            "listening_history",
            ""
        ) ?: ""
    )
        .split("|||")
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .take(5)
}

fun bookTotalKey(
    bookTitle: String
): String {

    return "book_total_" +
        safeFileName(
            bookTitle
        )
}

fun bookUrlKey(
    bookTitle: String
): String {

    return "book_url_" +
        safeFileName(
            bookTitle
        )
}

fun bookCoverKey(
    bookTitle: String
): String {

    return "book_cover_" +
        safeFileName(
            bookTitle
        )
}
