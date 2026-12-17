package com.opentune.ui.server

import com.opentune.data.model.Song
import com.opentune.data.subsonic.Subsonic

/**
 * The orders the "All songs" page shows its list in. [SERVER] is what the server itself
 * answers with — nothing is re-sorted for it, so the list reads as Navidrome lists it —
 * and the rest are read here, over the songs already fetched.
 *
 * One entry per field, not per direction: tapping the chosen field again runs it the other
 * way, and the menu marks which way that is with an arrow.
 */
enum class SongSort(val label: String, val ascendingByDefault: Boolean = true) {
    SERVER("服务器顺序"),
    TITLE("标题"),
    ARTIST("艺术家"),
    ALBUM("专辑"),
    ADDED("添加时间", ascendingByDefault = false),
}

/** [songs] in [sort]; the server's own order is left exactly as it arrived unless turned around. */
fun List<Song>.sortedFor(sort: SongSort, ascending: Boolean = sort.ascendingByDefault): List<Song> {
    if (sort == SongSort.SERVER) return if (ascending) this else asReversed()
    fun key(text: String?) = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    if (sort == SongSort.ADDED) {
        // A song the server gave no date for stays after the dated ones, whichever way they run.
        val missing = if (ascending) Long.MAX_VALUE else Long.MIN_VALUE
        return if (ascending) sortedBy { it.addedAt ?: missing } else sortedByDescending { it.addedAt ?: missing }
    }
    val order = when (sort) {
        SongSort.SERVER -> error("The server's own order is not sorted here")
        SongSort.TITLE -> compareBy<Song> { key(it.title) ?: "\uFFFF" }.thenBy { key(it.artist) ?: "\uFFFF" }
        SongSort.ARTIST -> compareBy<Song> { key(it.artist) ?: "\uFFFF" }
            .thenBy { key(it.albumName) ?: "\uFFFF" }
            .thenBy { key(it.title) ?: "\uFFFF" }
        SongSort.ALBUM -> compareBy<Song> { key(it.albumName) ?: "\uFFFF" }.thenBy { key(it.title) ?: "\uFFFF" }
        SongSort.ADDED -> error("Added time is sorted above")
    }
    return sortedWith(if (ascending) order else order.reversed())
}

/** How the albums page draws its list. */
enum class AlbumLayout { LIST, GRID }

/**
 * The orders the albums page can ask the server for, each one the API's own name for it.
 * [SERVER] is the API's default, which is what the page opens on: the server's own order.
 */
enum class AlbumSort(val api: String, val label: String) {
    SERVER(Subsonic.DEFAULT_ALBUM_SORT, "服务器顺序"),
    A_TO_Z("alphabeticalByName", "标题"),
    BY_ARTIST("alphabeticalByArtist", "艺术家"),
    FREQUENT("frequent", "最常播放"),
    RECENT("recent", "最近播放"),
    FAVOURITED("starred", "已收藏"),
}
