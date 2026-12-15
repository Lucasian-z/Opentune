package com.opentune.data.covers

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.opentune.data.download.DownloadEntry
import com.opentune.data.download.DownloadState
import com.opentune.data.download.Downloads
import com.opentune.data.library.SongRef
import com.opentune.data.model.Song
import java.io.File
import java.net.URI
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Which cover a song shows, and where it comes from: a downloaded song's own file and never the
 * network, or the listener's own server — asked for once, then shown from the phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LocalCoversTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** A one-pixel PNG: what a server sends is kept as it is. */
    private val picture: ByteArray = Base64.getDecoder()
        .decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==")

    @Test
    fun aServerSongsCoverIsFetchedOnceAndShownFromThePhoneAfterThat() = runBlocking {
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; picture }
        val song = Song("subsonic:tr-11", "Song", "Band", "subsonic://cover/al-11")
        // Nothing on the phone yet: the row keeps its placeholder.
        assertNull(LocalCovers.current(song))
        LocalCovers.prepare(song)
        val cover = LocalCovers.current(song)
        assertNotNull("the server's cover shows once it's here", cover)
        assertTrue("kept as a file on the phone, not a link", cover!!.startsWith("file:"))
        assertTrue(File(URI(cover)).isFile)
        assertEquals(1, asked)
        // Another song on the same album finds that one copy, and asks for nothing.
        val sameAlbum = Song("subsonic:tr-12", "Another", "Band", "subsonic://cover/al-11")
        assertEquals(cover, LocalCovers.current(sameAlbum))
        LocalCovers.prepare(sameAlbum)
        assertEquals("one request serves every song of the album", 1, asked)
    }

    @Test
    fun aServerThatDidNotAnswerLeavesThePlaceholderAndIsNotAskedAgainAtOnce() = runBlocking {
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; null }
        val song = Song("subsonic:tr-21", "Song", "Band", "subsonic://cover/al-21")
        LocalCovers.prepare(song)
        assertNull(LocalCovers.current(song))
        LocalCovers.prepare(song)
        assertEquals("a server that didn't answer isn't asked again at once", 1, asked)
    }

    @Test
    fun aDownloadedSongsCoverComesFromItsFileAndNeverFromTheNetwork() = runBlocking {
        Downloads.init(app)
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; picture }
        val audio = File(app.filesDir, "tr-31.audio").apply { writeBytes(ByteArray(64) { 1 }) }
        val savedCover = File(app.filesDir, "tr-31.jpg").apply { writeBytes(picture) }
        val song = Song("subsonic:tr-31", "Song", "Band", "subsonic://cover/al-31")
        Downloads.put(song.videoId) {
            DownloadEntry(SongRef.of(song), state = DownloadState.DONE, path = audio.path, artPath = savedCover.path)
        }
        LocalCovers.prepare(song)
        assertEquals(
            "the cover saved beside the file stands in for a file with no picture of its own",
            savedCover.toURI().toString(),
            LocalCovers.current(song),
        )
        LocalCovers.prepare(song)
        assertEquals("a downloaded song never asks the server for a cover", 0, asked)
    }

    @Test
    fun thePlayerAsksForASharperCoverThanARow() {
        assertEquals(LocalCovers.SMALL_PX, LocalCovers.grade(160))
        assertEquals(LocalCovers.LARGE_PX, LocalCovers.grade(1200))
    }
}
