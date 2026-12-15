package com.opentune.data.covers

import android.content.Context
import android.media.MediaMetadataRetriever
import com.opentune.data.DebugLog as Log
import com.opentune.data.download.Downloads
import com.opentune.data.library.LibraryArtwork
import com.opentune.data.model.Song
import com.opentune.data.subsonic.Subsonic
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Covers this phone already holds, and nothing else: the picture a download saved
 * beside its file, the picture inside a downloaded file, or a copy kept by
 * [LibraryArtwork] from an earlier visit. Nothing here goes to the network, so a
 * song from the listener's own server shows a cover offline, and shows its
 * placeholder rather than a fetched one when none of these is here.
 */
object LocalCovers {
    private const val TAG = "LocalCovers"

    /** Where pictures read out of downloaded files are kept, so a file is read once. */
    private var dir: File? = null
    private val reading = Mutex()

    private val _known = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Pictures read out of downloaded files so far, by song id. A [StateFlow] because a
     * row or the player that had no cover when it was first drawn has one a moment later.
     */
    val known: StateFlow<Map<String, String>> = _known.asStateFlow()

    fun init(context: Context) {
        dir = File(context.filesDir, "local-covers").apply { mkdirs() }
    }

    /** The cover [song] has on this phone right now, or null when it has none. */
    fun current(song: Song): String? = current(song.videoId, song.thumbnailUrl)

    /** As [current], for a song known only by its id and its stored [thumbnailUrl]. */
    fun current(videoId: String, thumbnailUrl: String?): String? =
        saved(videoId) ?: _known.value[videoId] ?: cached(thumbnailUrl)

    private fun saved(videoId: String): String? = Downloads.artFor(videoId)?.toURI()?.toString()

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
     * Reads the picture inside [song]'s downloaded file, once, so the frames after it need no
     * file I/O. A download that saved no cover of its own (the server had none) gets one here.
     */
    suspend fun prepare(song: Song) {
        if (saved(song.videoId) != null || _known.value[song.videoId] != null) return
        withContext(Dispatchers.IO) {
            val file = Downloads.fileFor(song.videoId) ?: return@withContext
            reading.withLock {
                if (_known.value[song.videoId] != null) return@withLock
                val kept = dir?.let { File(it, hash("${song.videoId}:${file.length()}:${file.lastModified()}")) }
                val picture = kept?.takeIf { it.isFile && it.length() > 0 }?.toURI()?.toString()
                    ?: kept?.let { write(pictureOf(file), it) }?.toURI()?.toString()
                if (picture != null) _known.value = _known.value + (song.videoId to picture)
            }
        }
    }

    /**
     * The picture stored inside [audio] (an MP3's ID3 frame, a FLAC's picture block, an M4A's
     * cover), or null when it has none or Android can't read it. Never touches the network.
     */
    fun pictureOf(audio: File): ByteArray? = runCatching {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(audio.path)
            retriever.embeddedPicture
        } finally {
            runCatching { retriever.release() }
        }
    }.onFailure { Log.w(TAG, "Couldn't read the picture inside ${audio.name}", it) }.getOrNull()?.takeIf { it.isNotEmpty() }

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

    private fun hash(text: String) =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
