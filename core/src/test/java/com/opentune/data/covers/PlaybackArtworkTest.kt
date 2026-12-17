package com.opentune.data.covers

import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackArtworkTest {
    @Test fun laterMetadataCannotReplaceThePlayingCover() {
        var preferred: List<String> = emptyList()
        val art = PlaybackArtwork { preferred }
        val song = Song("one", "Song", "Artist", "https://images.test/cover=w120-h120")
        assertEquals("https://images.test/cover=w1200-h1200", art.choose(song))
        preferred = listOf("https://images.test/other")
        assertEquals("https://images.test/cover=w1200-h1200", art.choose(song.copy(thumbnailUrl = "https://images.test/new")))
        preferred = emptyList()
        art.choose(song.copy(videoId = "two"))
        assertEquals("https://images.test/cover=w1200-h1200", art.choose(song))
    }

    @Test fun aSharperCoverForTheSameTrackReplacesTheFirstOnce() {
        val art = PlaybackArtwork { emptyList() }
        val song = Song("one", "Song", "Artist", "https://images.test/cover=w120-h120")
        assertEquals("https://images.test/cover=w1200-h1200", art.choose(song))
        val apple = "https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/100x100bb.jpg"
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/1200x1200bb.jpg", art.choose(song, apple))
        // Later metadata still can't move it.
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/Music/x.jpg/1200x1200bb.jpg", art.choose(song.copy(thumbnailUrl = "https://images.test/new")))
        // A downloaded song keeps the cover saved with it.
        val saved = PlaybackArtwork { listOf("file:/saved-cover.jpg") }
        assertEquals("file:/saved-cover.jpg", saved.choose(song, apple))
    }

    @Test fun missingCoverAcceptsLaterMetadataForTheSameTrack() {
        val art = PlaybackArtwork { emptyList() }
        val song = Song("late", "Song", "Artist", null)
        assertEquals(null, art.choose(song))
        assertEquals("https://images.test/cover", art.choose(song.copy(thumbnailUrl = "https://images.test/cover")))
        assertEquals("https://images.test/cover", art.choose(song.copy(thumbnailUrl = "https://images.test/different")))
    }

    @Test fun eachImageHostIsResizedItsOwnWay() {
        assertEquals("https://is1-ssl.mzstatic.com/a.jpg/3000x3000bb.jpg", "https://is1-ssl.mzstatic.com/a.jpg/100x100bb.jpg".artworkAt(4000))
        assertEquals("https://cdn-images.dzcdn.net/images/cover/a/160x160-000000-80-0-0.jpg", "https://cdn-images.dzcdn.net/images/cover/a/1000x1000-000000-80-0-0.jpg".artworkAt(160))
        assertEquals("https://cdn-images.dzcdn.net/images/cover/a/1200x1200-000000-80-0-0.jpg", "https://cdn-images.dzcdn.net/images/cover/a/1000x1000-000000-80-0-0.jpg".artworkAt(2000))
        assertEquals("https://coverartarchive.org/release-group/g/front-250", "https://coverartarchive.org/release-group/g/front-1200".artworkAt(160))
        // A cover the archive has only at 500px isn't asked for at 1200.
        assertEquals("https://coverartarchive.org/release-group/g/front-500", "https://coverartarchive.org/release-group/g/front-500".artworkAt(1200))
    }

    @Test fun switchingTracksWithoutAResolvedCoverNeverShowsTheLastSongsCover() {
        val art = PlaybackArtwork { if (it.videoId == "one") listOf("file:/saved-cover.jpg") else emptyList() }
        assertEquals("file:/saved-cover.jpg", art.choose(Song("one", "One", "Artist", null)))
        assertEquals("https://images.test/two", art.choose(Song("two", "Two", "Artist", "https://images.test/two")))
    }

    @Test fun aServerSongsCoverIsItsOwnServersAndNeverACatalogueOne() {
        val art = PlaybackArtwork { emptyList() }
        val song = Song("subsonic:tr-1", "Song", "Artist", "subsonic://cover/al-9")
        // With nothing on the phone, the player draws the listener's own server's cover address —
        // the same one the song's page draws — rather than nothing, as a list row does.
        assertEquals("subsonic://cover/al-9", art.choose(song))
        // A catalogue cover found for it doesn't replace it.
        assertEquals("subsonic://cover/al-9", art.choose(song, "https://is1-ssl.mzstatic.com/a.jpg/1000x1000bb.jpg"))
    }

    @Test fun aDownloadedServerSongsCoverStaysThroughALaterCatalogueOne() {
        val saved = PlaybackArtwork { listOf("file:/downloads/subsonic:tr-1.jpg") }
        val song = Song("subsonic:tr-1", "Song", "Artist", "subsonic://cover/al-9")
        assertEquals("file:/downloads/subsonic:tr-1.jpg", saved.choose(song))
        assertEquals("file:/downloads/subsonic:tr-1.jpg", saved.choose(song, "https://is1-ssl.mzstatic.com/a.jpg/1000x1000bb.jpg"))
    }

    @Test fun aServerSongsCoverReadLaterReplacesTheServersAddress() {
        // The player starts on the server's address, then the copy this phone read lands.
        var local: List<String> = listOf("subsonic://cover/al-9")
        val art = PlaybackArtwork { local }
        val song = Song("subsonic:tr-1", "Song", "Artist", "subsonic://cover/al-9")
        assertEquals("subsonic://cover/al-9", art.choose(song))
        local = listOf("file:/covers/tr-1.jpg", "subsonic://cover/al-9")
        assertEquals("file:/covers/tr-1.jpg", art.choose(song))
    }

    @Test fun aSharperCopyOfThePhonesOwnPictureTakesOverWhileItPlays() {
        // A list row asked for the server's small cover first; the player's own copy lands after.
        var local: List<String> = listOf("file:/covers/al-9-160", "subsonic://cover/al-9")
        val art = PlaybackArtwork { local }
        val song = Song("subsonic:tr-1", "Song", "Artist", "subsonic://cover/al-9")
        assertEquals("file:/covers/al-9-160", art.choose(song))
        local = listOf("file:/covers/al-9-1000", "subsonic://cover/al-9")
        assertEquals("file:/covers/al-9-1000", art.choose(song))
        // A catalogue cover still doesn't take its place.
        assertEquals("file:/covers/al-9-1000", art.choose(song, "https://is1-ssl.mzstatic.com/a.jpg/1000x1000bb.jpg"))
    }
}
