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
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun aServerSongsCoversListEverySourceRowsAndThePlayerCanUse() = runBlocking {
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; picture }
        val song = Song("subsonic:tr-51", "Song", "Band", "subsonic://cover/al-51")
        // Nothing on the phone yet: the server's own cover address is still offered, as the page draws it.
        assertEquals(listOf("subsonic://cover/al-51"), LocalCovers.covers(song))
        LocalCovers.prepare(song)
        val cover = LocalCovers.current(song)
        assertNotNull(cover)
        // The phone's copy first, then the same server's address.
        assertEquals(listOf(cover, "subsonic://cover/al-51"), LocalCovers.covers(song))
        // The player asks for its size, and the row-sized copy still answers: no empty list.
        assertEquals(cover, LocalCovers.covers(song, 1200).first())
        assertEquals(1, asked)
    }

    @Test
    fun thePlayerAsksForASharperCoverThanARow() {
        assertEquals(LocalCovers.SMALL_PX, LocalCovers.grade(160))
        assertEquals(LocalCovers.LARGE_PX, LocalCovers.grade(1200))
    }

    /** A downloaded file's own picture is what its rows show, read without Android's retriever. */
    @Test
    fun aDownloadedFlacShowsThePictureInsideIt() = runBlocking {
        Downloads.init(app)
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; picture }
        val audio = File(app.filesDir, "tr-41.audio").apply { writeBytes(flacFixture()) }
        val song = Song("subsonic:tr-41", "Song", "Band", "subsonic://cover/al-41")
        Downloads.put(song.videoId) { DownloadEntry(SongRef.of(song), state = DownloadState.DONE, path = audio.path) }
        LocalCovers.prepare(song)
        val cover = LocalCovers.current(song)
        assertNotNull("the picture the FLAC carries is what the row shows", cover)
        assertTrue("kept on the phone as a file", cover!!.startsWith("file:"))
        assertArrayEquals("read out of the file as it is", coverFixture(), File(URI(cover)).readBytes())
        assertEquals("a file with its own picture asks the server for none", 0, asked)
    }

    /** A file with no picture, and none saved beside it, takes the cover its own server sends — once. */
    @Test
    fun aDownloadedFileWithNoPictureTakesItsServersCoverOnce() = runBlocking {
        Downloads.init(app)
        LocalCovers.init(app)
        var asked = 0
        LocalCovers.fetchCover = { _, _ -> asked++; picture }
        val audio = File(app.filesDir, "tr-42.audio").apply { writeBytes(ByteArray(64) { 1 }) }
        val song = Song("subsonic:tr-42", "Song", "Band", "subsonic://cover/al-42")
        Downloads.put(song.videoId) { DownloadEntry(SongRef.of(song), state = DownloadState.DONE, path = audio.path) }
        LocalCovers.prepare(song)
        val cover = LocalCovers.current(song)
        assertNotNull("the server's cover stands in for the file's missing one", cover)
        assertTrue(File(URI(cover!!)).isFile)
        assertEquals(1, asked)
        LocalCovers.prepare(song)
        assertEquals("kept from then on, so it isn't asked for again", 1, asked)
    }

    /** A finished download whose cover file is empty gets the picture from its own file, filled in once. */
    @Test
    fun aFinishedDownloadWithAnEmptyCoverFileIsFilledIn() = runBlocking {
        Downloads.init(app)
        LocalCovers.init(app)
        val audio = File(app.filesDir, "tr-43.audio").apply { writeBytes(flacFixture()) }
        val empty = File(app.filesDir, "tr-43.jpg").apply { writeBytes(ByteArray(0)) }
        // The cover is written as "<id>.jpg", so this id has no colon in it: Windows, where the
        // tests run, won't have one in a file's name, and the rest of the app's id is a colon.
        val song = Song("tr-43", "Song", "Band", "subsonic://cover/al-43")
        Downloads.put(song.videoId) {
            DownloadEntry(SongRef.of(song), state = DownloadState.DONE, path = audio.path, artPath = empty.path)
        }
        Downloads.backfillMissingArt()
        val art = Downloads.artFor(song.videoId)
        assertNotNull("a cover is written beside a download that had none", art)
        assertArrayEquals(coverFixture(), art!!.readBytes())
        assertEquals("and its place is recorded for the lists and the player", art.path, Downloads.entryNow(song.videoId)?.artPath)
    }

    @Test
    fun anErrorPageIsNotACover() {
        assertFalse(LocalCovers.isPicture(ByteArray(0)))
        assertFalse(LocalCovers.isPicture("<!doctype html><h1>Not found</h1>".toByteArray()))
        assertTrue(LocalCovers.isPicture(picture))
    }

    private fun flacFixture(): ByteArray =
        javaClass.getResourceAsStream("/covers/cover-flac.flac")!!.use { it.readBytes() }

    private fun coverFixture(): ByteArray =
        javaClass.getResourceAsStream("/covers/cover.png")!!.use { it.readBytes() }
}
