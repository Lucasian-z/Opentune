package com.opentune.data.covers

import android.content.Context
import com.opentune.data.DebugLog as Log
import com.opentune.data.download.DownloadAudio
import com.opentune.data.download.Downloads
import com.opentune.data.library.LibraryArtwork
import com.opentune.data.model.ROW_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.data.settings.AppSettings
import com.opentune.data.subsonic.Subsonic
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * The covers a list row, the player and the media session show, and where each comes from.
 *
 * A downloaded song shows the picture inside its own file ([EmbeddedPicture]), and the cover its
 * download saved beside the file when the file carries none, and the cover the listener's own
 * server sends when neither has one. A song that isn't downloaded shows the cover that same
 * server sends (`getCoverArt`), kept on the phone from then on — one copy per cover address, so
 * an album's dozen rows ask for it once and a later visit with the server unreachable still
 * shows it. That server is the only place a cover is ever fetched from; nothing here reads a
 * catalogue, a CDN or any other cover service. With none of these the row keeps its placeholder.
 */
object LocalCovers {
    private const val TAG = "LocalCovers"

    /**
     * The two sizes a cover from the server is kept at: a list row's, and the player's. Rows ask
     * for the small one, so scrolling a long list costs a few kilobytes a cover rather than a
     * player-sized picture for every row.
     */
    internal const val SMALL_PX = ROW_ART_PX
    internal const val LARGE_PX = 1000

    /** From this size up, the player's copy is the one asked for. */
    private const val LARGE_FROM_PX = 480

    /** Past this in each folder, the oldest pictures go; one let go is read again when it's next drawn. */
    private const val MAX_BYTES = 100L * 1024 * 1024

    /** How long a cover the server didn't send is left alone before it's asked for again. */
    private const val RETRY_MS = 60_000L

    /**
     * How long a downloaded file found to carry no picture is left alone before it's read again.
     * Not forever: a file was once judged pictureless by a reader that couldn't open it at all,
     * and a failure that lasts the whole process leaves the song without a cover until the app
     * is started again.
     */
    private const val NO_PICTURE_RETRY_MS = 5 * 60_000L

    /** Where pictures read out of downloaded files are kept, so a file is read once. */
    private var dir: File? = null
    /** Where covers the listener's own server sent are kept, so each is asked for once. */
    private var serverDir: File? = null

    private val reading = Mutex()
    /** A few at a time: a long list scrolled quickly mustn't open a request per row. */
    private val fetching = Semaphore(3)
    /** One fetch per cover at a time, however many rows ask for it together. */
    private val locks = List(8) { Mutex() }
    /** Covers the server didn't send, and when it was asked: not asked again for a while. */
    private val failedAt = ConcurrentHashMap<String, Long>()
    /**
     * Downloaded files read and found to carry no picture, and when they were read: not read
     * again for a while, but read again after that rather than never.
     */
    private val withoutPicture = ConcurrentHashMap<String, Long>()

    /** Where a cover comes from; swapped in tests for one that doesn't go to the network. */
    internal var fetchCover: suspend (String, Int) -> ByteArray? = { ref, px -> Subsonic.cover(ref, px) }

    private val _known = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Covers this phone holds that it didn't when a row was first drawn, by song id and by cover
     * address. A [StateFlow] because a row or the player that had no cover when it was first drawn
     * has one a moment later.
     */
    val known: StateFlow<Map<String, String>> = _known.asStateFlow()

    fun init(context: Context) {
        val base = File(context.filesDir, "local-covers").apply { mkdirs() }
        dir = base
        serverDir = File(base, "server").apply { mkdirs() }
    }

    /** The cover [song] has on this phone right now, or null when it has none yet. */
    fun current(song: Song, px: Int = ROW_ART_PX): String? = current(song.videoId, song.thumbnailUrl, px)

    /**
     * Every address [song]'s cover can be drawn from, best first — the same list for a list row,
     * the player, the mini bar and the media session, so none of them can end up without a cover
     * another has: the copy this phone holds ([current], at [px]'s size or the other one), then
     * the listener's own server's cover, then the copy kept at the other size. A downloaded song's
     * own picture always leads; a song from somewhere else keeps its own thumbnail last.
     *
     * A server song never falls outside its own server: the addresses after the local copy are
     * that server's cover and the other size of the same copy, never a catalogue or a CDN.
     */
    fun covers(song: Song, px: Int = ROW_ART_PX): List<String> = buildList {
        current(song, px)?.let(::add)
        val address = song.thumbnailUrl
        if (Subsonic.isCoverRef(address)) {
            // The app's image loader turns the reference into this server's getCoverArt address.
            address?.let(::add)
            val other = if (grade(px) == SMALL_PX) LARGE_PX else SMALL_PX
            current(song, other)?.let(::add)
        } else if (!Subsonic.isSubsonic(song.videoId)) {
            address?.artworkAt(px)?.let(::add)
        }
    }.distinct()

    /**
     * As [current], for a song known only by its id and its stored [thumbnailUrl]: the picture
     * inside its downloaded file, then the cover its download saved, then one the server sent on
     * an earlier visit at [px]'s size (or the other size), then a copy [LibraryArtwork] kept.
     * Nothing is requested here.
     */
    fun current(videoId: String, thumbnailUrl: String?, px: Int = ROW_ART_PX): String? =
        held(videoId)
            ?: saved(videoId)
            ?: serverCover(thumbnailUrl, px)
            ?: cached(thumbnailUrl)

    /** A picture [known] holds, while it's still on the phone (a folder past its cap lets the oldest go). */
    private fun held(key: String?): String? {
        key ?: return null
        val uri = _known.value[key] ?: return null
        return uri.takeIf { runCatching { File(URI(uri)).isFile }.getOrDefault(false) }
    }

    /** The cover a download saved beside its file, if it's still there. */
    private fun saved(videoId: String): String? =
        Downloads.artFor(videoId)?.takeIf { it.isFile && it.length() > 0 }?.toURI()?.toString()

    /**
     * A cover the server sent for [thumbnailUrl] on an earlier visit, at [px]'s size; the other
     * size stands in while the right one is on its way, since a smaller picture is still a picture.
     */
    private fun serverCover(thumbnailUrl: String?, px: Int): String? {
        if (thumbnailUrl == null || !Subsonic.isCoverRef(thumbnailUrl)) return null
        val other = if (grade(px) == SMALL_PX) LARGE_PX else SMALL_PX
        return uriOf(serverTarget(thumbnailUrl, grade(px))) ?: uriOf(serverTarget(thumbnailUrl, other))
    }

    /**
     * A cover kept by [LibraryArtwork] on an earlier visit, under the same address. A server's
     * cover is stored without credentials, so it's asked for as the URL it would be fetched at;
     * neither form is requested here, only looked for on disk.
     */
    private fun cached(thumbnailUrl: String?): String? {
        thumbnailUrl ?: return null
        return LibraryArtwork.local(thumbnailUrl)
            ?: Subsonic.resolveCover(thumbnailUrl)?.let(LibraryArtwork::local)
    }

    /**
     * Gives [song] the cover this phone can show it with. A downloaded song's picture is read out
     * of its file once, with the cover its download saved as the fallback; a file with neither
     * takes the cover the listener's own server sends, as any other song does, and keeps it. That
     * server is the only place a cover is fetched from, and a cover already kept is never asked
     * for again.
     */
    suspend fun prepare(song: Song, px: Int = ROW_ART_PX) {
        val file = Downloads.fileFor(song.videoId)
        if (file != null && pictureOfDownload(song.videoId, file)) return
        // A song from somewhere else keeps its own thumbnail, which the row draws as it is.
        val ref = song.thumbnailUrl?.takeIf(Subsonic::isCoverRef) ?: return
        keepServerCover(ref, px)
    }

    /**
     * Reads the picture inside [file] once, so the frames after it need no file I/O, and keeps the
     * cover the download saved beside it when the file has none of its own. True when the song
     * now has a cover of its own here; false when it has neither and the server is next.
     */
    private suspend fun pictureOfDownload(videoId: String, file: File): Boolean = withContext(Dispatchers.IO) {
        if (_known.value[videoId] == null) {
            val stamp = "$videoId:${file.length()}:${file.lastModified()}"
            val readAt = withoutPicture[stamp]
            if (readAt == null || System.currentTimeMillis() - readAt >= NO_PICTURE_RETRY_MS) {
                reading.withLock {
                    if (_known.value[videoId] == null) {
                        val kept = dir?.let { File(it, hash(stamp)) }
                        val picture = uriOf(kept) ?: uriOf(kept?.let { write(pictureOf(file), it) })
                        val cover = picture ?: saved(videoId)
                        if (cover != null) {
                            _known.value = _known.value + (videoId to cover)
                            withoutPicture.remove(stamp)
                            if (picture != null) prune(dir)
                        } else {
                            withoutPicture[stamp] = System.currentTimeMillis()
                        }
                    }
                }
            }
        }
        _known.value[videoId] != null
    }

    /**
     * Keeps the cover [ref] names, at [px]'s size, from the listener's own server — once: a row
     * scrolled past again finds its copy and asks for nothing, and a server that didn't answer
     * isn't asked again for a minute. Called for a song that isn't downloaded, and for a
     * downloaded one whose file carries no picture and has none saved beside it.
     */
    private suspend fun keepServerCover(ref: String, px: Int) {
        val wanted = grade(px)
        if (uriOf(serverTarget(ref, wanted)) != null) return
        // A row is served by a copy of either size; the player asks for its own, sharper one.
        if (wanted == SMALL_PX && uriOf(serverTarget(ref, LARGE_PX)) != null) return
        if (!AppSettings.isOnline()) return
        val key = "$ref@$wanted"
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_MS) return
        withContext(Dispatchers.IO) {
            locks[Math.floorMod(key.hashCode(), locks.size)].withLock {
                if (uriOf(serverTarget(ref, wanted)) != null) return@withLock
                val target = serverTarget(ref, wanted) ?: return@withLock
                val picture = fetching.withPermit { runCatching { fetchCover(ref, wanted) }.getOrNull() }
                // An error page or a truncated answer isn't a cover: keeping it would leave the
                // song with a broken picture for good, so it's treated as a failed fetch.
                if (picture == null || !isPicture(picture) || write(picture, target) == null) {
                    failedAt[key] = System.currentTimeMillis()
                    return@withLock
                }
                failedAt.remove(key)
                prune(serverDir)
                _known.value = _known.value + (ref to target.toURI().toString())
            }
        }
    }

    /**
     * The picture stored inside [audio] (a FLAC's picture block, an MP3's ID3 APIC frame, an
     * M4A's `covr`, an Ogg cover comment), or null when it has none. Read from the file's own
     * tags rather than through Android's retriever, which reads nothing from the generic
     * `.audio` name a download is stored under. Never touches the network.
     */
    fun pictureOf(audio: File): ByteArray? {
        val picture = EmbeddedPicture.of(audio)
        // A file that carries no picture is worth a line: its container, size and first bytes
        // say whether the download is what it claims to be.
        if (picture == null && audio.length() > 0) {
            Log.w(TAG, "No picture in ${audio.name}: ${DownloadAudio.codec(audio) ?: "unknown"} container, " +
                "${audio.length()} bytes, starts ${head(audio)}")
        }
        return picture
    }

    /**
     * Whether [picture] begins like an image this phone can draw. A server that answers with an
     * error page, or with nothing at all, hasn't sent a cover: keeping that as one would leave a
     * song showing a broken picture for good.
     */
    internal fun isPicture(picture: ByteArray?): Boolean {
        if (picture == null || picture.size < 4) return false
        fun at(i: Int) = picture[i].toInt() and 0xFF
        return when {
            at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> true                       // JPEG
            at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47 -> true      // PNG
            at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46 -> true                       // GIF
            at(0) == 0x42 && at(1) == 0x4D -> true                                        // BMP
            picture.size >= 12 && at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
                at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50 -> true // WebP
            // HEIF and AVIF: an ISO media file, whose brand says which.
            picture.size >= 12 && at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70 -> true
            else -> false
        }
    }

    /** [file]'s first twelve bytes as hex: as much as says what a container is. */
    private fun head(file: File): String = runCatching {
        file.inputStream().use { input ->
            val bytes = ByteArray(12)
            val read = input.read(bytes)
            if (read <= 0) "" else (0 until read).joinToString(" ") { "%02x".format(bytes[it].toInt() and 0xFF) }
        }
    }.getOrDefault("")

    /** Keeps [picture] at [target]; the file when it was written, null when there was nothing to write. */
    fun write(picture: ByteArray?, target: File): File? {
        picture ?: return null
        val tmp = File(target.path + ".tmp")
        return runCatching {
            tmp.writeBytes(picture)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
            target.takeIf { it.isFile && it.length() > 0 }
        }.onFailure { Log.w(TAG, "Couldn't keep ${target.name}", it) }.getOrNull().also { if (it == null) tmp.delete() }
    }

    /** Which of the two sizes a request for [px] is served by. */
    internal fun grade(px: Int): Int = if (px >= LARGE_FROM_PX) LARGE_PX else SMALL_PX

    private fun serverTarget(ref: String, px: Int): File? = serverDir?.let { File(it, hash("$ref@$px")) }

    private fun uriOf(file: File?): String? = file?.takeIf { it.isFile && it.length() > 0 }?.toURI()?.toString()

    /** The oldest of [folder]'s pictures go once it's past its cap; a picture let go is read again when it's drawn. */
    private fun prune(folder: File?) {
        val files = folder?.listFiles()?.filter { !it.name.endsWith(".tmp") }?.sortedBy { it.lastModified() } ?: return
        var bytes = files.sumOf { it.length() }
        for (file in files) {
            if (bytes <= MAX_BYTES) break
            val size = file.length()
            if (file.delete()) bytes -= size
        }
    }

    private fun hash(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
