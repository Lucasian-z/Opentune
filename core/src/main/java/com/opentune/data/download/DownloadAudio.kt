package com.opentune.data.download

import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.mp4.Mp4Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.mkv.MatroskaExtractor
import java.io.File
import java.io.IOException

/** Use the same container sniffers as playback before marking a download complete. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object DownloadAudio {
    fun validate(file: File, expected: com.opentune.data.addons.AddonStream? = null) {
        if (expected?.codec == "flac") {
            val header = ByteArray(42).also { bytes -> java.io.DataInputStream(file.inputStream()).use { it.readFully(bytes) } }
            val actual = com.opentune.data.lossless.LosslessSource.flacInfo(header)
                ?: throw IOException("The download did not contain the promised FLAC audio")
            if ((expected.bits != null && expected.bits != actual.bits) ||
                (expected.sampleRate != null && expected.sampleRate != actual.sampleRate))
                throw IOException("The downloaded FLAC quality changed; trying another source")
        }
        if (file.length() == 0L) throw IOException("The server returned empty audio")
        val extractors = arrayOf(Mp4Extractor(), FragmentedMp4Extractor(), MatroskaExtractor(), androidx.media3.extractor.mp3.Mp3Extractor(),
            androidx.media3.extractor.flac.FlacExtractor(), androidx.media3.extractor.wav.WavExtractor(), androidx.media3.extractor.ogg.OggExtractor())
        try {
            val playable = extractors.any { extractor ->
                file.inputStream().buffered().use { stream ->
                    val input = DefaultExtractorInput({ buffer, offset, length -> stream.read(buffer, offset, length) }, 0, file.length())
                    try { extractor.sniff(input) } catch (_: IOException) { false }
                }
            }
            if (!playable) throw IOException("The server returned unreadable audio. Please retry the download.")
        } finally {
            extractors.forEach { it.release() }
        }
    }

    /**
     * The codec named by [file]'s first bytes. A server hands its file over under a generic
     * name, and its format is what the file itself says: FLAC, MP3, AAC, Ogg, WAV or M4A.
     */
    fun codec(file: File): String? = runCatching {
        file.inputStream().use { input ->
            val head = ByteArray(12)
            val n = input.read(head)
            if (n < 2) return@use null
            fun at(i: Int) = head[i].toInt() and 0xFF
            when {
                n >= 4 && at(0) == 0x66 && at(1) == 0x4C && at(2) == 0x61 && at(3) == 0x43 -> "flac"
                n >= 4 && at(0) == 0x4F && at(1) == 0x67 && at(2) == 0x67 && at(3) == 0x53 -> "ogg"
                n >= 4 && at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 -> "wav"
                n >= 3 && at(0) == 0x49 && at(1) == 0x44 && at(2) == 0x33 -> "mp3"
                // A bare frame: MP3's layer bits are non-zero, ADTS AAC's are zero.
                at(0) == 0xFF && (at(1) and 0xE0) == 0xE0 -> if (((at(1) shr 1) and 0x3) == 0) "aac" else "mp3"
                n >= 8 && at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70 -> "m4a"
                else -> null
            }
        }
    }.getOrNull()
}
