package com.opentune.data.covers

import com.opentune.data.download.DownloadAudio
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Base64

/**
 * The picture a song's own file carries, read from the file's own metadata rather than through
 * Android's `MediaMetadataRetriever`: that one hands back nothing for a downloaded file, which
 * this app keeps under a generic `.audio` name, so a hi-res FLAC's cover never reached a row.
 *
 * The container is the one [DownloadAudio] names from the file's first bytes, so what's read
 * here and what the player sniffs agree: a FLAC PICTURE block, an MP3's ID3v2 APIC frame, an
 * M4A's `covr` atom, or an Ogg Vorbis/Opus `METADATA_BLOCK_PICTURE` comment. Everything is
 * plain Kotlin over the file: no network, no new dependency, and a malformed tag gives null
 * rather than an exception.
 */
internal object EmbeddedPicture {
    /** Past this a tag isn't believed: no cover is this large, and it isn't held in memory. */
    private const val MAX_PICTURE = 32 * 1024 * 1024
    /** How much of an ID3v2 tag is read; a longer one is not opened at all. */
    private const val MAX_TAG = 16 * 1024 * 1024
    /** A FLAC picture block's front cover type. */
    private const val FRONT_COVER = 3

    /** The picture inside [file], or null when it carries none (or its tags can't be read). */
    fun of(file: File): ByteArray? = runCatching {
        when (DownloadAudio.codec(file)) {
            "flac" -> flac(file)
            "mp3" -> id3(file)
            "m4a" -> mp4(file)
            "ogg" -> ogg(file)
            else -> null
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    // ---- FLAC -------------------------------------------------------------------

    /** A FLAC's metadata blocks, of which type 6 is a picture. */
    private fun flac(file: File): ByteArray? = FileInputStream(file).buffered().use { input ->
        val magic = ByteArray(4)
        if (!input.readFully(magic) || !magic.isType("fLaC")) return null
        var other: ByteArray? = null
        val header = ByteArray(4)
        while (input.readFully(header)) {
            val last = (header[0].toInt() and 0x80) != 0
            val type = header[0].toInt() and 0x7F
            val length = ((header[1].toInt() and 0xFF) shl 16) or
                ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
            if (type == 6 && length in 1..MAX_PICTURE) {
                val block = ByteArray(length)
                if (!input.readFully(block)) return other
                val picture = pictureBlock(block)
                // The front cover is the one to show; any other (a back scan) only stands in.
                if (picture != null) {
                    if (picture.first == FRONT_COVER) return picture.second
                    if (other == null) other = picture.second
                }
            } else if (!input.skipFully(length.toLong())) {
                return other
            }
            if (last) break
        }
        other
    }

    /** The image in a FLAC-style picture block (also what an Ogg cover comment holds): its type and data. */
    private fun pictureBlock(block: ByteArray): Pair<Int, ByteArray>? {
        val cursor = Cursor(block)
        val type = cursor.int() ?: return null
        val mimeLength = cursor.int() ?: return null
        if (!cursor.skip(mimeLength)) return null
        val descriptionLength = cursor.int() ?: return null
        if (!cursor.skip(descriptionLength)) return null
        // Width, height, colour depth and palette size: not needed to draw it.
        repeat(4) { cursor.int() ?: return null }
        val size = cursor.int() ?: return null
        val data = cursor.bytes(size) ?: return null
        return if (data.isEmpty()) null else type to data
    }

    // ---- MP3: an ID3v2 tag's APIC frame ------------------------------------------

    private fun id3(file: File): ByteArray? = FileInputStream(file).use { input ->
        val head = ByteArray(10)
        if (!input.readFully(head)) return null
        if (!(head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte())) return null
        val major = head[3].toInt() and 0xFF
        // Frames are laid out differently before 2.3; such a tag is left alone.
        if (major !in 3..4) return null
        val flags = head[5].toInt() and 0xFF
        val size = syncsafe(head, 6) ?: return null
        if (size !in 1..MAX_TAG) return null
        val tag = ByteArray(size)
        if (!input.readFully(tag)) return null
        val frames = if ((flags and 0x80) != 0) deunsynchronised(tag) else tag
        var at = 0
        if ((flags and 0x40) != 0) {
            // The extended header comes first; its size field counts itself in 2.4 and not in 2.3.
            at = if (major >= 4) syncsafe(frames, 0) ?: return null else (be32(frames, at) ?: return null) + 4
        }
        while (at + 10 <= frames.size) {
            if (frames[at] == 0.toByte()) break // padding from here on
            val id = String(frames, at, 4, Charsets.ISO_8859_1)
            val frameSize = if (major >= 4) syncsafe(frames, at + 4) ?: break else be32(frames, at + 4) ?: break
            if (frameSize <= 0 || at + 10 + frameSize > frames.size) break
            val frameFlags = if (major >= 4) frames[at + 9].toInt() and 0xFF else 0
            if (id == "APIC") return apic(frame(frames, at + 10, frameSize, frameFlags))
            at += 10 + frameSize
        }
        null
    }

    /** An APIC frame's body with the tag's own encodings undone. */
    private fun frame(tag: ByteArray, start: Int, size: Int, flags: Int): ByteArray {
        var body = tag.copyOfRange(start, start + size)
        if ((flags and 0x02) != 0) body = deunsynchronised(body)
        // A data length indicator sits at the front of the frame; the picture follows it.
        if ((flags and 0x01) != 0 && body.size > 4) body = body.copyOfRange(4, body.size)
        return body
    }

    /**
     * The image in an APIC frame: a text encoding byte, the picture's MIME type, its type, a
     * description, then the picture itself. The MIME type and the description each end at a
     * zero byte, two of them for the UTF-16 encodings.
     */
    private fun apic(body: ByteArray): ByteArray? {
        if (body.size < 4) return null
        val encoding = body[0].toInt() and 0xFF
        var at = 1
        val mimeEnd = body.indexOfByte(0, at) ?: return null
        at = mimeEnd + 1
        if (at >= body.size) return null
        at++ // the picture's type: 3 is a front cover, but any picture is one to show
        if (encoding == 1 || encoding == 2) {
            var end = -1
            while (at + 1 < body.size) {
                if (body[at] == 0.toByte() && body[at + 1] == 0.toByte()) {
                    end = at
                    break
                }
                at += 2
            }
            if (end < 0) return null
            at = end + 2
        } else {
            val descriptionEnd = body.indexOfByte(0, at) ?: return null
            at = descriptionEnd + 1
        }
        if (at >= body.size) return null
        return body.copyOfRange(at, body.size)
    }

    // ---- M4A: an MP4 `covr` atom ------------------------------------------------

    /** The image in a `moov/udta/meta/ilst/covr` atom. */
    private fun mp4(file: File): ByteArray? = RandomAccessFile(file, "r").use { raf ->
        val end = raf.length()
        val moov = atom(raf, 0, end, "moov") ?: return null
        val udta = atom(raf, moov.start, moov.end, "udta") ?: return null
        val meta = atom(raf, udta.start, udta.end, "meta") ?: return null
        // `meta` is a full box: four bytes of version and flags before its children.
        val ilst = atom(raf, meta.start + 4, meta.end, "ilst") ?: return null
        val covr = atom(raf, ilst.start, ilst.end, "covr") ?: return null
        val data = atom(raf, covr.start, covr.end, "data") ?: return null
        // `data` starts with an eight-byte type and locale, then the picture.
        val length = data.end - data.start - 8
        if (length <= 0 || length > MAX_PICTURE) return null
        raf.seek(data.start + 8)
        ByteArray(length.toInt()).also { raf.readFully(it) }
    }

    private class Span(val start: Long, val end: Long)

    /** Where the child atom [name] starts and ends within [start]..[end]; null when there's none. */
    private fun atom(raf: RandomAccessFile, start: Long, end: Long, name: String): Span? {
        var at = start
        while (at + 8 <= end) {
            raf.seek(at)
            var size = raf.readInt().toLong() and 0xFFFFFFFFL
            val type = readType(raf) ?: return null
            var header = 8L
            when (size) {
                1L -> {
                    // A 64-bit size follows the type.
                    size = raf.readLong()
                    header = 16L
                }
                // The atom runs to the end of its container.
                0L -> size = end - at
            }
            if (size < header || at + size > end) return null
            if (type == name) return Span(at + header, at + size)
            at += size
        }
        return null
    }

    private fun readType(raf: RandomAccessFile): String? {
        val bytes = ByteArray(4)
        if (raf.read(bytes) < 4) return null
        return String(bytes, Charsets.ISO_8859_1)
    }

    // ---- Ogg: Vorbis or Opus cover comment --------------------------------------

    /**
     * The picture an Ogg stream's comment header names in `METADATA_BLOCK_PICTURE` (a base64
     * FLAC picture block) or the older `COVERART` (base64 image data). The comment header is
     * the stream's second packet, so only that far is read.
     */
    private fun ogg(file: File): ByteArray? = FileInputStream(file).buffered().use { input ->
        val packet = ByteArrayOutputStream()
        var packets = 0
        val page = ByteArray(27)
        while (packets < 2) {
            if (!input.readFully(page) || !page.isType("OggS")) return null
            val segmentCount = page[26].toInt() and 0xFF
            val lengths = ByteArray(segmentCount)
            if (!input.readFully(lengths)) return null
            for (segment in lengths) {
                val length = segment.toInt() and 0xFF
                val data = ByteArray(length)
                if (!input.readFully(data)) return null
                packet.write(data)
                // A segment shorter than 255 bytes ends the packet.
                if (length == 255) continue
                packets++
                if (packets == 2) return comment(packet.toByteArray())
                packet.reset()
            }
        }
        null
    }

    private fun comment(packet: ByteArray): ByteArray? {
        val start = when {
            packet.isType("OpusTags") -> 8
            packet.size > 7 && packet[0] == 3.toByte() && packet.isType("vorbis", 1) -> 7
            else -> return null
        }
        var at = start
        val vendorLength = le32(packet, at) ?: return null
        at += 4 + vendorLength
        val count = le32(packet, at) ?: return null
        at += 4
        var other: ByteArray? = null
        repeat(count.coerceAtMost(64)) {
            val length = le32(packet, at) ?: return other
            at += 4
            if (length < 0 || at + length > packet.size) return other
            val field = String(packet, at, length, Charsets.UTF_8)
            at += length
            val block = when {
                field.startsWith("METADATA_BLOCK_PICTURE=", ignoreCase = true) ->
                    decode(field.substringAfter('='))?.let(::pictureBlock)
                field.startsWith("COVERART=", ignoreCase = true) ->
                    decode(field.substringAfter('='))?.let { FRONT_COVER to it }
                else -> null
            } ?: return@repeat
            if (block.first == FRONT_COVER) return block.second
            if (other == null) other = block.second
        }
        return other
    }

    private fun decode(base64: String): ByteArray? =
        runCatching { Base64.getDecoder().decode(base64.trim()) }.getOrNull()

    // ---- Reading ----------------------------------------------------------------

    /** Reads [bytes] front to back; a read past its end gives null rather than an exception. */
    private class Cursor(private val bytes: ByteArray) {
        private var at = 0

        fun int(): Int? {
            if (at + 4 > bytes.size) return null
            val value = ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
            at += 4
            return value
        }

        fun skip(count: Int): Boolean {
            if (count < 0 || at + count > bytes.size) return false
            at += count
            return true
        }

        fun bytes(count: Int): ByteArray? {
            if (count < 0 || at + count > bytes.size) return null
            return bytes.copyOfRange(at, at + count).also { at += count }
        }
    }

    private fun InputStream.readFully(buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val n = read(buffer, read, buffer.size - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun InputStream.skipFully(count: Long): Boolean {
        var left = count
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) {
                left -= skipped
                continue
            }
            if (read() < 0) return false
            left--
        }
        return true
    }

    private fun ByteArray.isType(type: String, from: Int = 0): Boolean {
        if (from < 0 || from + type.length > size) return false
        for (i in type.indices) {
            if (this[from + i] != type[i].code.toByte()) return false
        }
        return true
    }

    private fun ByteArray.indexOfByte(value: Int, from: Int): Int? {
        for (i in from.coerceAtLeast(0) until size) {
            if (this[i] == value.toByte()) return i
        }
        return null
    }

    /** A four-byte ID3 size: seven bits a byte, the top bit always clear. */
    private fun syncsafe(bytes: ByteArray, at: Int): Int? {
        if (at + 4 > bytes.size) return null
        var value = 0
        for (i in 0 until 4) {
            val byte = bytes[at + i].toInt() and 0xFF
            if (byte and 0x80 != 0) return null
            value = (value shl 7) or byte
        }
        return value
    }

    private fun be32(bytes: ByteArray, at: Int): Int? {
        if (at + 4 > bytes.size) return null
        return ((bytes[at].toInt() and 0xFF) shl 24) or ((bytes[at + 1].toInt() and 0xFF) shl 16) or
            ((bytes[at + 2].toInt() and 0xFF) shl 8) or (bytes[at + 3].toInt() and 0xFF)
    }

    private fun le32(bytes: ByteArray, at: Int): Int? {
        if (at + 4 > bytes.size) return null
        return (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or ((bytes[at + 3].toInt() and 0xFF) shl 24)
    }

    /** The bytes an unsynchronised tag had zeroes put between: every 0xFF was followed by a 0x00. */
    private fun deunsynchronised(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(bytes.size)
        var at = 0
        while (at < bytes.size) {
            val byte = bytes[at++]
            out.write(byte.toInt())
            if (byte == 0xFF.toByte() && at < bytes.size && bytes[at] == 0.toByte()) at++
        }
        return out.toByteArray()
    }
}
