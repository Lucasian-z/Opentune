package com.opentune.data.download

import android.content.Context
import com.opentune.data.DebugLog as Log
import com.opentune.data.Pills
import com.opentune.data.subsonic.Subsonic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * "Download all" for the listener's own Subsonic/Navidrome server. The server has no
 * single "every song" call that every implementation agrees on, so its albums are read
 * in pages ([Subsonic.albums]) and each album's songs are queued through [Downloads],
 * which fetches every file and keeps it for offline listening.
 */
object ServerDownloads {
    data class Progress(
        val running: Boolean = false,
        val albumsDone: Int = 0,
        val albumsTotal: Int = 0,
        val songsQueued: Int = 0,
        val error: String? = null,
    )

    /** What the Subsonic API allows for one [Subsonic.albums] page. */
    private const val PAGE = 500
    /** Albums read at once: enough to keep the network busy without hammering the server. */
    private const val ALBUMS_AT_ONCE = 4
    /** A guard against a server that ignores the offset and would otherwise repeat for ever. */
    private const val MAX_ALBUMS = 100_000

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(Progress())
    val state: StateFlow<Progress> = _state.asStateFlow()
    private var job: Job? = null

    /** Queues every song on the connected server; a second call while one runs does nothing. */
    @Synchronized
    fun start(context: Context) {
        if (Subsonic.server.value == null || job?.isActive == true) return
        val app = context.applicationContext
        job = scope.launch {
            _state.value = Progress(running = true)
            try {
                val albums = albumList()
                _state.update { it.copy(albumsTotal = albums.size) }
                var queued = 0
                albums.chunked(ALBUMS_AT_ONCE).forEach { batch ->
                    val songs = coroutineScope {
                        batch.map { album ->
                            async { runCatching { Subsonic.album(album.id).second }.getOrDefault(emptyList()) }
                        }.awaitAll().flatten()
                    }
                    // Only what isn't here yet: a song already saved (or on its way) is left alone.
                    songs.forEach { if (Downloads.enqueue(app, it)) queued++ }
                    _state.update {
                        it.copy(albumsDone = (it.albumsDone + batch.size).coerceAtMost(albums.size), songsQueued = queued)
                    }
                }
                _state.update { it.copy(running = false, albumsDone = albums.size) }
                if (queued == 0) {
                    Pills.info(com.opentune.i18n.Tr.t("Every song on your server is downloaded already"), app)
                } else {
                    Pills.done(com.opentune.i18n.Tr.f("Downloading {0} new songs from your server", queued), app)
                }
            } catch (e: CancellationException) {
                _state.update { it.copy(running = false) }
                throw e
            } catch (e: Exception) {
                Log.w("ServerDownloads", "Listing the server failed", e)
                val reason = e.message ?: com.opentune.i18n.Tr.t("The server didn't answer")
                _state.update { it.copy(running = false, error = reason) }
                Pills.error(com.opentune.i18n.Tr.f("Couldn't read your server: {0}", reason), app)
            }
        }
    }

    /** Stops reading more albums; files already queued carry on downloading. */
    fun stop() {
        job?.cancel()
        job = null
        _state.update { it.copy(running = false) }
    }

    private suspend fun albumList(): List<Subsonic.Album> {
        val seen = HashSet<String>()
        val albums = ArrayList<Subsonic.Album>()
        var offset = 0
        while (albums.size < MAX_ALBUMS) {
            val page = Subsonic.albums("alphabeticalByName", PAGE, offset)
            if (page.isEmpty()) break
            val fresh = page.filter { seen.add(it.id) }
            albums += fresh
            offset += page.size
            _state.update { it.copy(albumsTotal = albums.size) }
            // Only a page with nothing new means the end, or a server that ignored the offset.
            // A server that returns fewer than PAGE per page is still paged through to the end.
            if (fresh.isEmpty()) break
        }
        return albums
    }
}
