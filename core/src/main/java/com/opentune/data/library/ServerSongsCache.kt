package com.opentune.data.library

import android.content.Context
import com.opentune.data.DebugLog as Log
import com.opentune.data.SavedFile
import com.opentune.data.model.Song
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The "All songs" page's list as the server last handed it over, kept in the
 * server's own order, so the page opens with the server unreachable and shows
 * the same songs — and their covers, where this phone holds them — as it did
 * when it could be read. Nothing here is re-sorted: it is the server's answer.
 */
object ServerSongsCache {
    private const val TAG = "ServerSongsCache"

    /** Every song on a library as big as [MAX_SONGS]; more than that is cut at the end. */
    private const val MAX_SONGS = 60_000

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Song.serializer())
    private var root: File? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The newest list to write, and the server it belongs to: a page-by-page read writes once. */
    private val queued = Channel<Pair<String, List<Song>>>(Channel.CONFLATED)
    private var started = false

    fun init(context: Context) {
        root = File(context.filesDir, "server-songs").apply { mkdirs() }
        if (started) return
        started = true
        scope.launch {
            for (first in queued) {
                // Read page after page, the list changes faster than it's worth writing: the last wins.
                var latest = first
                while (true) {
                    delay(SAVE_DELAY_MS)
                    latest = queued.tryReceive().getOrNull() ?: break
                }
                keepNow(latest.first, latest.second)
            }
        }
    }

    /** The list kept for [key] (the server's address and user), or empty when none is kept. */
    suspend fun read(key: String): List<Song> = withContext(Dispatchers.IO) {
        val file = file(key)?.takeIf { it.isFile } ?: return@withContext emptyList()
        SavedFile(file, TAG).read(emptyList()) { json.decodeFromString(serializer, it) }
    }

    /** Keeps [songs] as [key]'s list, in the order given; written a moment later. */
    fun keep(key: String, songs: List<Song>) {
        if (root == null || songs.isEmpty()) return
        queued.trySend(key to songs.take(MAX_SONGS))
    }

    private fun keepNow(key: String, songs: List<Song>) {
        val file = file(key) ?: return
        runCatching {
            SavedFile(file, TAG).write(json.encodeToString(serializer, songs))
        }.onFailure { Log.w(TAG, "Couldn't keep the server's songs: ${it.message}") }
    }

    private fun file(key: String): File? = root?.let {
        val name = MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { b -> "%02x".format(b) }
        File(it, "$name.json")
    }

    private const val SAVE_DELAY_MS = 1_200L
}

/**
 * [items] in the order the server lists their songs in [kept], the list it last handed over
 * ([ServerSongsCache]): the ones it has, in its own order, then the ones it doesn't, in the
 * order [items] came in. "All songs" and Downloads both read the library this way, so the
 * same songs sit in the same places on each.
 */
fun <T> List<T>.inServerOrder(kept: List<Song>, id: (T) -> String): List<T> {
    if (kept.isEmpty() || isEmpty()) return this
    val place = HashMap<String, Int>(kept.size)
    kept.forEachIndexed { i, song -> if (song.videoId !in place) place[song.videoId] = i }
    if (place.isEmpty()) return this
    // sortedBy is stable, so songs the server's list doesn't name keep their own order, after it.
    return sortedBy { place[id(it)] ?: Int.MAX_VALUE }
}
