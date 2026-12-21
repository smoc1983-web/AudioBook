package com.audiobookdownloader

import java.net.URI

private val bookRoutes = mapOf(
    "bookinfo.net" to Regex("/(?!api/|audio/|download/|search/|user/)[a-z0-9-]+/[a-z0-9-]+/[a-z0-9-]+/?"),
    "knigoblud.club" to Regex("/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}/?"),
    "audiokniga-online.ru" to Regex("/[0-9]+-[a-z0-9-]+\\.html"),
    "author.today" to Regex("/work/[0-9]+/?"),
    "litres.ru" to Regex("/(?:book|audiobook)/[a-z0-9-]+/[a-z0-9-]+-[0-9]+/?")
)

/** Only human-facing public pages, never a chapter, stream, query or local path. */
internal fun publicBookCard(title: String, address: String): String? {
    if (title.isBlank() || title.length > 300 || address.length > 512 ||
        title.any { it.isISOControl() || it == '/' || it == '\\' }) return null
    val uri = runCatching { URI(address) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    if (uri.scheme != "https" || uri.rawAuthority != host || uri.rawQuery != null ||
        uri.rawFragment != null) return null
    val route = bookRoutes[host.removePrefix("www.")]
    if (route != null) {
        if (!route.matches(uri.rawPath)) return null
    } else {
        // The catalogue registry also accepts broad slugs. Exclude encoded paths and media extensions.
        if (!Regex("/(?:[a-zA-Z0-9_-]+/)*[a-zA-Z0-9_-]+(?:[.]html)?/?").matches(uri.rawPath) ||
            !AbExtraSources.book(address)) return null
    }
    return title.trim() + "\n" + address
}

internal fun bookCardText(title:String, author:String, page:String):String {
    fun safe(value:String) = value.trim().takeIf {
        it.length in 1..300 && it.none { ch -> ch.isISOControl() || ch=='/' || ch=='\\' } &&
            !it.contains("://") && !it.startsWith("content:",true)
    }
    val name=safe(title) ?: "Аудиокнига"
    val link=publicBookCard(title,page)?.substringAfterLast('\n')
    val source=link ?: AbExtraSources.name(page).takeIf { it.isNotBlank() }?.let { "Источник: $it" }
    return listOfNotNull(name,safe(author),source).joinToString("\n")
}

internal fun editionCover(selected:String, discovered:String)=selected.ifBlank { discovered }
internal fun coverSlot(edition:String)="online_cover_v2_$edition"
