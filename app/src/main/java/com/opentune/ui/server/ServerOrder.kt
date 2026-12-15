package com.opentune.ui.server

import com.opentune.data.model.Song
import com.opentune.data.subsonic.Subsonic

/**
 * The orders the "All songs" page shows its list in. [SERVER] is what the server itself
 * answers with — nothing is re-sorted for it, so the list reads as Navidrome lists it —
 * and the rest are read here, over the songs already fetched.
 */
enum class SongSort(val label: String) {
    SERVER("Server order"),
    TITLE_A_TO_Z("Title, A to Z"),
    TITLE_Z_TO_A("Title, Z to A"),
    ARTIST("Artist"),
    ALBUM("Album"),
}

/** [songs] in [sort]; the server's own order is left exactly as it arrived. */
fun List<Song>.sortedFor(sort: SongSort): List<Song> {
    fun key(text: String?) = text?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    return when (sort) {
        SongSort.SERVER -> this
        SongSort.TITLE_A_TO_Z -> sortedBy { key(it.title) ?: "\uFFFF" }
        SongSort.TITLE_Z_TO_A -> sortedByDescending { key(it.title) ?: "" }
        SongSort.ARTIST -> sortedWith(compareBy<Song> { key(it.artist) ?: "\uFFFF" }.thenBy { key(it.albumName) ?: "\uFFFF" })
        SongSort.ALBUM -> sortedWith(compareBy<Song> { key(it.albumName) ?: "\uFFFF" }.thenBy { key(it.title) ?: "\uFFFF" })
    }
}

/** How the albums page draws its list. */
enum class AlbumLayout { LIST, GRID }

/**
 * The orders the albums page can ask the server for, each one the API's own name for it.
 * [SERVER] is the API's default, which is what the page opens on: the server's own order.
 */
enum class AlbumSort(val api: String, val label: String) {
    SERVER(Subsonic.DEFAULT_ALBUM_SORT, "Server order"),
    A_TO_Z("alphabeticalByName", "Title, A to Z"),
    BY_ARTIST("alphabeticalByArtist", "Artist"),
    FREQUENT("frequent", "Most played"),
    RECENT("recent", "Played lately"),
    FAVOURITED("starred", "Favourited"),
}
