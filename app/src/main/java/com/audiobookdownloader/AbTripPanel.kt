package com.audiobookdownloader

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.sp
import java.util.Locale

private fun tripTime(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        ms <= 0 -> "0 мин"
        minutes == 0L -> "меньше минуты"
        minutes < 60 -> "$minutes мин"
        else -> "${minutes / 60} ч ${minutes % 60} мин"
    }
}

@Composable
internal fun AbTripPanel(
    data: AbScreenData, books: List<LibraryBook>, ref: BookRef, theme: AbTheme,
    submit: (BookRef, List<AudioTrack>) -> Unit, close: () -> Unit
) {
    val state = data.playback
    var minutes by rememberSaveable(ref.editionId, ref.title) { mutableIntStateOf(60) }
    val cached by AbAudioDurations.state.collectAsState()
    val tracks = state.tracks
    val preview = remember(tracks, ref.title) {
        EditionDownloadRules.isPreviewPlaylist(ref.title, tracks.map { it.src }, tracks.map { it.title })
    }
    if (preview || state.sourceType != "online" || tracks.any {
            it.editionId.isNotBlank() && it.editionId != ref.editionId
        }) {
        Text("Для этого издания загрузка недоступна.", color = theme.muted)
        return
    }

    val chapters = remember(tracks, ref, books, data.downloads, data.downloadedIndex,
        state.trackIndex, state.durationMs, data.durations, cached) {
        val sources = findDownloadedBook(books, ref.title, ref.editionId)?.files
            ?.mapTo(hashSetOf()) { libraryTrackSource(it) }.orEmpty()
        val queued = data.downloads.asSequence()
            .filter { it.book == ref.title && it.state == TrackState.DOWNLOADING }
            .map { it.track.title to it.track.src }.toHashSet()
        val fileKeys = tracks.map { safeFileName(it.title).lowercase(Locale.ROOT) }
        val occurrences = fileKeys.groupingBy { it }.eachCount()
        tracks.mapIndexed { index, track ->
            val duration = state.durationMs.takeIf { index == state.trackIndex && it > 0 }
                ?: cached[track.src]?.takeIf { it > 0 }
                ?: data.durations[track.src]?.takeIf { it > 0 } ?: track.durationMs
            val status = when {
                track.src in sources -> TripStatus.READY
                !isNetworkAudio(track.src) || track.title.isBlank() || occurrences[fileKeys[index]] != 1 ->
                    TripStatus.BLOCKED
                data.downloadedIndex.contains(ref.title, track.title, track.src) -> TripStatus.READY
                EditionDownloadRules.isSegmented(track.src) -> TripStatus.BLOCKED
                (track.title to track.src) in queued -> TripStatus.QUEUED
                else -> TripStatus.MISSING
            }
            TripChapter(duration.toLong(), status)
        }
    }
    val plan = planTrip(chapters, state.trackIndex, state.positionMs.toLong(), state.speed, minutes.takeIf { it > 0 })
    Text("С главы ${state.trackIndex + 1} · ${formatMillis(state.positionMs)} · ${state.speed}×", color = theme.text)
    Text("Без сети сейчас — " + tripTime(plan.offlineMs), color = theme.accent, fontSize = 15.sp)
    for (choice in listOf(60, 120, 0)) {
        AbButton(if (choice == 0) "До конца книги" else "$choice минут", theme,
            primary = minutes == choice) { minutes = choice }
    }
    if (plan.unknownTime) {
        Text(if (minutes == 0) "Длительность части глав неизвестна."
            else "Время главы неизвестно. Расчёт остановлен на ней. Для всех оставшихся глав выберите «До конца книги».",
            color = theme.muted)
    } else {
        Text("После загрузки целых глав — " + tripTime(plan.plannedMs), color = theme.text)
    }
    plan.blockedAt?.let {
        Text("Глава ${it + 1} недоступна для скачивания. Загрузка остановится перед ней.", color = theme.error)
    }
    if (plan.queued > 0) Text("Уже в очереди · ${plan.queued}", color = theme.muted)
    if (plan.missing.isNotEmpty()) {
        AbButton("Скачать главы · ${plan.missing.size}", theme, primary = true) {
            val selected = plan.missing.map { i ->
                AudioTrack(tracks[i].title, (chapters[i].durationMs.coerceAtLeast(0) / 1000).toInt(), tracks[i].src)
            }
            submit(ref, selected)
            close()
        }
    } else if (plan.queued == 0 && plan.blockedAt == null) {
        Text("Дополнительная загрузка не требуется.", color = theme.muted)
    }
}
