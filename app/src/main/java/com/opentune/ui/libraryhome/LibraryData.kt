package com.opentune.ui.libraryhome

import com.opentune.data.download.Downloads
import com.opentune.data.history.History
import com.opentune.data.library.LibraryStore
import com.opentune.data.model.Song
import com.opentune.data.subsonic.Subsonic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What the library pages read: the connected Navidrome (or other Subsonic) server, and
 * what's on the phone when it can't be reached. One place for the counts, so the number
 * Home shows and the number the All songs page shows are the same true total, not the
 * part of the library a page happened to load.
 */
object LibraryData {

    /** How many records the library holds, counted from the whole library, not a page of it. */
    data class Stats(val songs: Int, val albums: Int, val artists: Int)

    /** A playlist as Home lists it: one made on the server, or one kept on this phone. */
    data class PlaylistItem(val id: String, val name: String, val songCount: Int, val cover: String?, val onServer: Boolean)

    data class Overview(
        val serverName: String?,
        val stats: Stats,
        val favourites: List<Song>,
        val playlists: List<PlaylistItem>,
        /** The server couldn't be read: what's here is the phone's own downloads. */
        val offline: Boolean,
    )

    data class Discover(
        val newAlbums: List<Subsonic.Album>,
        val newSongs: List<Song>,
        val playedAlbums: List<Subsonic.Album>,
        val playedSongs: List<Song>,
        val topAlbums: List<Subsonic.Album>,
        val topSongs: List<Song>,
        val randomSongs: List<Song>,
        val offline: Boolean,
    )

    /** Albums read per request while the library is counted; the server pages until it runs out. */
    private const val PAGE = 500
    /** A stop for a server that keeps answering: no library is this many albums long. */
    private const val MAX_PAGES = 60
    /** A count is good for a while: opening Home again doesn't walk the library again. */
    private const val STATS_TTL_MS = 10 * 60 * 1000L

    private val lock = Any()
    private var statsKey: String? = null
    private var statsAt = 0L
    private var stats: Stats? = null

    /** A pull on Home counts the library again. */
    fun invalidateStats() {
        synchronized(lock) { statsAt = 0L }
    }

    /** The server's own name for the pages' headers, or null while none is connected. */
    fun serverName(server: Subsonic.Server?): String? = server?.let {
        it.type?.replaceFirstChar { c -> c.uppercase() } ?: it.url.removePrefix("https://").removePrefix("http://")
    }

    /**
     * Every song, album and artist the server holds. Walked from the album list, page by
     * page, adding each album's own count: the Subsonic API has no total of its own, and
     * the number a paged list has loaded so far is not it. Cached for [STATS_TTL_MS], and
     * kept from the last time while the server can't be read.
     */
    suspend fun stats(force: Boolean = false): Stats = withContext(Dispatchers.IO) {
        val server = Subsonic.server.value ?: return@withContext localStats()
        val key = "${server.url}|${server.user}"
        synchronized(lock) {
            val kept = stats
            if (!force && kept != null && statsKey == key && System.currentTimeMillis() - statsAt < STATS_TTL_MS) {
                return@withContext kept
            }
        }
        var albums = 0
        var songs = 0
        var offset = 0
        var pages = 0
        val seen = HashSet<String>()
        var read = false
        while (pages < MAX_PAGES) {
            val page = runCatching { Subsonic.albumPage(PAGE, offset) }.getOrNull()
            // Nothing could be read at all: the count is unknown, rather than zero.
            if (page == null) break
            read = true
            if (page.isEmpty()) break
            val fresh = page.filter { seen.add(it.id) }
            if (fresh.isEmpty()) break
            albums += fresh.size
            songs += fresh.sumOf { it.songCount }
            offset += page.size
            pages++
        }
        if (!read) {
            // Nothing could be read: the last count stands rather than a made-up zero.
            synchronized(lock) { stats?.takeIf { statsKey == key } }?.let { return@withContext it }
            throw java.io.IOException("Couldn't read the library")
        }
        val artists = runCatching { Subsonic.artists().size }.getOrDefault(0)
        Stats(songs, albums, artists).also {
            synchronized(lock) {
                stats = it
                statsKey = key
                statsAt = System.currentTimeMillis()
            }
        }
    }

    /** The phone's own music, when there's no server to ask: its downloads. */
    fun localStats(): Stats {
        val done = Downloads.doneNow().map { it.song }
        return Stats(
            songs = done.size,
            albums = done.mapNotNull { it.albumName?.takeIf { a -> a.isNotBlank() } }.distinct().size,
            artists = done.map { it.artist }.filter { it.isNotBlank() }.distinct().size,
        )
    }

    /**
     * What Home shows before the server has answered, and all it ever shows with none
     * connected: the phone's own downloads. Read without touching the network, so the
     * page is up at once and the server's own counts and playlists take its place when
     * they arrive.
     */
    suspend fun localOverview(): Overview = withContext(Dispatchers.IO) {
        val server = Subsonic.server.value
        Overview(
            serverName = serverName(server),
            stats = localStats(),
            favourites = localFavourites(),
            playlists = localPlaylists(),
            // A server is configured: it may well answer, so nothing is said about it yet.
            offline = server == null,
        )
    }

    suspend fun overview(force: Boolean = false): Overview = withContext(Dispatchers.IO) {
        val server = Subsonic.server.value ?: return@withContext Overview(
            serverName = null,
            stats = localStats(),
            favourites = localFavourites(),
            playlists = localPlaylists(),
            offline = true,
        )
        val counted = runCatching { stats(force) }.getOrNull()
            ?: return@withContext Overview(serverName(server), localStats(), localFavourites(), localPlaylists(), offline = true)
        val favourites = favourites()
        val serverPlaylists = runCatching { Subsonic.playlists() }.getOrDefault(emptyList())
            .map { PlaylistItem(it.id, it.name, it.songCount, it.cover, onServer = true) }
        Overview(
            serverName = serverName(server),
            stats = counted,
            favourites = favourites,
            playlists = serverPlaylists + localPlaylists(),
            offline = false,
        )
    }

    /** Favourites: the server's starred songs, and the ones liked here, each once. */
    suspend fun favourites(): List<Song> = withContext(Dispatchers.IO) {
        val starred = runCatching { Subsonic.starred().songs }.getOrDefault(emptyList())
        (starred + localFavourites()).distinctBy { it.videoId }
    }

    private fun localFavourites(): List<Song> = LibraryStore.liked.value.map { it.toSong() }

    private fun localPlaylists(): List<PlaylistItem> = LibraryStore.playlists.value.map {
        PlaylistItem(it.id, it.name, it.songs.size, it.coverUrl, onServer = false)
    }

    /**
     * Discover's rows. Recently added and most played come from the server; recently
     * played and most played songs come from this phone's own history, which is what
     * it actually listened to. Without a server, the downloads and that history stand
     * in together.
     */
    suspend fun discover(): Discover = withContext(Dispatchers.IO) {
        val records = History.records.value
        val played = History.recents(records, 30)
        val top = mostPlayed(records, 20)
        val server = Subsonic.server.value
        if (server == null) {
            return@withContext Discover(
                newAlbums = emptyList(),
                newSongs = Downloads.doneNow().sortedByDescending { it.addedAt }.take(20).map { it.song.toSong() },
                playedAlbums = emptyList(),
                playedSongs = played,
                topAlbums = emptyList(),
                topSongs = top,
                randomSongs = Downloads.doneNow().map { it.song.toSong() }.shuffled().take(20),
                offline = true,
            )
        }
        val newest = runCatching { Subsonic.albums("newest", 20) }.getOrDefault(emptyList())
        val frequent = runCatching { Subsonic.albums("frequent", 20) }.getOrDefault(emptyList())
        val recent = runCatching { Subsonic.albums("recent", 20) }.getOrDefault(emptyList())
        // A few albums' songs are enough for the row under the albums, and are read from
        // the albums already fetched rather than from the whole library.
        val newSongs = runCatching { Subsonic.albumSongs(newest.take(3)) }.getOrDefault(emptyList()).take(20)
        val random = runCatching { Subsonic.randomSongs(20) }.getOrDefault(emptyList())
        Discover(
            newAlbums = newest,
            newSongs = newSongs,
            playedAlbums = recent,
            playedSongs = played,
            topAlbums = frequent,
            topSongs = top,
            randomSongs = random,
            offline = newest.isEmpty() && frequent.isEmpty() && recent.isEmpty(),
        )
    }

    /** The songs played most on this phone, most played first, each once. */
    private fun mostPlayed(records: List<com.opentune.data.history.PlayRecord>, limit: Int): List<Song> {
        val counts = records.groupingBy { it.videoId }.eachCount()
        return records.asSequence()
            .distinctBy { it.videoId }
            .sortedByDescending { counts[it.videoId] ?: 0 }
            .take(limit)
            .map { it.toSong() }
            .toList()
    }

    /** Search on the server; the downloads are searched when there's no server to ask. */
    suspend fun search(query: String): Subsonic.Results = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext Subsonic.Results(emptyList(), emptyList(), emptyList())
        val server = Subsonic.server.value
        if (server == null) {
            val found = Downloads.doneNow().map { it.song.toSong() }.filter {
                it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) ||
                    it.albumName.orEmpty().contains(q, ignoreCase = true)
            }
            return@withContext Subsonic.Results(emptyList(), emptyList(), found)
        }
        Subsonic.search(q)
    }
}

/** What the Search page is showing: songs, albums or artists. */
enum class LibraryFilter(val label: String) {
    SONGS("歌曲"),
    ALBUMS("专辑"),
    ARTISTS("艺术家"),
}
