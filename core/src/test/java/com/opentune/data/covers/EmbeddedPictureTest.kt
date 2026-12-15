package com.opentune.data.covers

import com.opentune.data.download.DownloadAudio
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The picture inside a song's own file, read from its tags.
 *
 * The fixtures are real files made by an encoder — a FLAC whose PICTURE block holds a 96×96 PNG,
 * an MP3's ID3v2 APIC frame, an M4A's `covr` atom and an Ogg comment header, each carrying the
 * same PNG — so what's read here is the tag as encoders write it, not bytes this test laid out.
 */
class EmbeddedPictureTest {
    /** The PNG every fixture carries, and what reading each one must give back. */
    private val cover: ByteArray by lazy { resource("cover.png").readBytes() }

    @Test
    fun aFlacsPictureBlockIsRead() {
        val audio = resource("cover-flac.flac")
        assertEquals("the container is named from the file's first bytes", "flac", DownloadAudio.codec(audio))
        assertArrayEquals(cover, EmbeddedPicture.of(audio))
    }

    @Test
    fun anMp3sApicFrameIsRead() {
        val audio = resource("cover-mp3.mp3")
        assertEquals("mp3", DownloadAudio.codec(audio))
        assertArrayEquals(cover, EmbeddedPicture.of(audio))
    }

    @Test
    fun anM4asCoverIsRead() {
        val audio = resource("cover-m4a.m4a")
        assertEquals("m4a", DownloadAudio.codec(audio))
        assertArrayEquals(cover, EmbeddedPicture.of(audio))
    }

    @Test
    fun anOggsCoverCommentIsRead() {
        val audio = resource("cover-ogg.ogg")
        assertEquals("ogg", DownloadAudio.codec(audio))
        assertArrayEquals(cover, EmbeddedPicture.of(audio))
    }

    /**
     * A download is stored as `<id>.audio`, whatever it holds; the picture is still found, since
     * what the file is comes from its own first bytes.
     */
    @Test
    fun aDownloadedFilesGenericNameIsNoObstacle() {
        val audio = copy(resource("cover-flac.flac"), "subsonic-tr-51.audio")
        assertArrayEquals(cover, LocalCovers.pictureOf(audio))
    }

    @Test
    fun aFileWithoutAPictureGivesNone() {
        val junk = File.createTempFile("outro-junk-", ".audio").apply {
            deleteOnExit()
            writeBytes(ByteArray(64) { 0x41 })
        }
        assertNull(EmbeddedPicture.of(junk))
        assertNull("a file that isn't a container it knows gives nothing", LocalCovers.pictureOf(junk))
    }

    /** A FLAC cut off before its picture block's data: a broken tag is no picture, not a crash. */
    @Test
    fun aTruncatedFlacGivesNone() {
        val flac = resource("cover-flac.flac").readBytes()
        val cut = File.createTempFile("outro-cut-", ".audio").apply {
            deleteOnExit()
            writeBytes(flac.copyOfRange(0, 60))
        }
        assertNull(EmbeddedPicture.of(cut))
    }

    private fun resource(name: String): File {
        val file = File.createTempFile("outro-embedded-", "-$name").apply { deleteOnExit() }
        javaClass.getResourceAsStream("/covers/$name")!!.use { input ->
            file.outputStream().use(input::copyTo)
        }
        return file
    }

    private fun copy(from: File, name: String): File =
        File(from.parentFile, name).apply {
            deleteOnExit()
            writeBytes(from.readBytes())
        }
}
