package com.opentune.ui.server

import com.opentune.data.model.Song
import com.opentune.data.subsonic.Subsonic
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerOrderTest {
    private fun song(id: String, title: String, artist: String, album: String? = null, addedAt: Long? = null) =
        Song("subsonic:$id", title, artist, "subsonic://cover/$id", albumName = album, addedAt = addedAt)

    @Test fun theServersOwnOrderIsTheOrderItArrivedIn() {
        val listed = listOf(song("3", "Zebra", "Band"), song("1", "Apple", "Another band"), song("2", "Middle", "Zed"))
        assertEquals(listed, listed.sortedFor(SongSort.SERVER))
        // Tapping the server's order again turns the list around.
        assertEquals(listed.reversed(), listed.sortedFor(SongSort.SERVER, ascending = false))
    }

    @Test fun theOtherOrdersReadTheSongsAlreadyFetched() {
        val listed = listOf(song("3", "Zebra", "Band", "Zoo"), song("1", "Apple", "Another band", "Apple LP"), song("2", "middle", "Zed", "Middle LP"))
        assertEquals(listOf("Apple", "middle", "Zebra"), listed.sortedFor(SongSort.TITLE).map { it.title })
        assertEquals(listOf("Zebra", "middle", "Apple"), listed.sortedFor(SongSort.TITLE, ascending = false).map { it.title })
        assertEquals(listOf("Another band", "Band", "Zed"), listed.sortedFor(SongSort.ARTIST).map { it.artist })
        assertEquals(listOf("Zed", "Band", "Another band"), listed.sortedFor(SongSort.ARTIST, ascending = false).map { it.artist })
        assertEquals(listOf("Apple LP", "Middle LP", "Zoo"), listed.sortedFor(SongSort.ALBUM).map { it.albumName })
    }

    @Test fun songsWithoutAnArtistOrAlbumGoLast() {
        val listed = listOf(song("1", "Song", ""), song("2", "Song", "Band", "Beta"), song("3", "Song", "Band", "Alpha"))
        fun ids(sort: SongSort) = listed.sortedFor(sort).map { it.videoId.removePrefix("subsonic:") }
        // No artist: after every song that has one; one band's songs then read by album.
        assertEquals(listOf("3", "2", "1"), ids(SongSort.ARTIST))
        // No album: after every song that has one.
        assertEquals(listOf("3", "2", "1"), ids(SongSort.ALBUM))
    }

    @Test fun theAddedTimeRunsNewestFirstUntilTurnedAround() {
        val listed = listOf(
            song("old", "Old", "Band", addedAt = 1_000L),
            song("none", "No date", "Band"),
            song("new", "New", "Band", addedAt = 3_000L),
        )
        // A song the server gave no date for stays after the dated ones, either way.
        assertEquals(listOf("New", "Old", "No date"), listed.sortedFor(SongSort.ADDED).map { it.title })
        assertEquals(listOf("Old", "New", "No date"), listed.sortedFor(SongSort.ADDED, ascending = true).map { it.title })
    }

    @Test fun everyFieldHasOneEntryAndTheLabelsAreChinese() {
        // No field is split into an ascending and a descending copy; the direction is a tap away.
        assertEquals(SongSort.entries.size, SongSort.entries.map { it.label }.distinct().size)
        assertEquals(listOf("服务器顺序", "标题", "艺术家", "专辑", "添加时间"), SongSort.entries.map { it.label })
    }

    @Test fun theAlbumsDefaultIsTheServersDefault() {
        assertEquals(Subsonic.DEFAULT_ALBUM_SORT, AlbumSort.SERVER.api)
        assertEquals("newest", AlbumSort.SERVER.api)
        // Every other order is the API's own name, so the server does the sorting.
        assertEquals("alphabeticalByName", AlbumSort.A_TO_Z.api)
        assertEquals("alphabeticalByArtist", AlbumSort.BY_ARTIST.api)
    }
}
