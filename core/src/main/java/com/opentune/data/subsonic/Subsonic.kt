package com.opentune.data.subsonic

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.opentune.data.DebugLog as Log
import com.opentune.data.Http
import com.opentune.data.model.Song
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * Your own music server, through the (Open)Subsonic API: Navidrome, Gonic,
 * Airsonic, Nextcloud Music, LMS and others. Songs stream untouched
 * (`format=raw`), so FLAC and hi-res files play as they are stored.
 *
 * Sign-in uses the API's token scheme: md5(password + salt) with a random
 * salt. The password itself is never stored; the token and salt are, in
 * app-private storage left out of backups, since together they let anyone
 * sign in to the server.
 *
 * Server songs are [Song]s whose id starts with [PREFIX]. Their cover is
 * stored as `subsonic://cover/<id>`, carrying no credentials, and turned
 * into a real URL only when an image is loaded ([resolveCover]), so the
 * token never ends up in history, playlists or an exported backup.
 */
object Subsonic {
    const val PREFIX = "subsonic:"
    private const val COVER_PREFIX = "subsonic://cover/"
    private const val TAG = "Subsonic"
    private const val API_VERSION = "1.16.1"
    private const val CLIENT = "Outro"

    data class Server(val url: String, val user: String, val token: String, val salt: String, val type: String?)

    data class Album(
        val id: String,
        val name: String,
        val artist: String,
        val artistId: String?,
        val cover: String?,
        val songCount: Int,
        val year: Int?,
    )

    data class Artist(val id: String, val name: String, val cover: String?, val albumCount: Int)

    data class Playlist(val id: String, val name: String, val songCount: Int, val cover: String?)

    data class Results(val artists: List<Artist>, val albums: List<Album>, val songs: List<Song>)

    /** A play that couldn't be sent (offline, or the server was unreachable), kept for the next connection. */
    @Serializable
    private data class PendingScrobble(val id: String, val at: Long, val server: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val pendingSerializer = ListSerializer(PendingScrobble.serializer())
    private val pendingLock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var flushJob: Job? = null
    private var prefs: SharedPreferences? = null
    private val _server = MutableStateFlow<Server?>(null)
    val server: StateFlow<Server?> = _server.asStateFlow()

    /**
     * Whether the server answered the last thing asked of it: false after a request failed,
     * true again at the next answer. Read before playing a song only the server can stream,
     * so the listener is told rather than left waiting on a server that isn't there.
     */
    private val _reachable = MutableStateFlow(true)
    val reachable: StateFlow<Boolean> = _reachable.asStateFlow()

    /** The orders the album list can be asked for; the server's own default first. */
    const val DEFAULT_ALBUM_SORT = "newest"

    fun init(context: Context) {
        val p = context.getSharedPreferences("subsonic", Context.MODE_PRIVATE)
        prefs = p
        val url = p.getString(K_URL, null)
        val user = p.getString(K_USER, null)
        val token = p.getString(K_TOKEN, null)
        val salt = p.getString(K_SALT, null)
        if (url != null && user != null && token != null && salt != null) _server.value = Server(url, user, token, salt, p.getString(K_TYPE, null))
        flushPendingScrobbles()
    }

    fun isSubsonic(id: String) = id.startsWith(PREFIX)

    /**
     * Signs in with [address] (a scheme is optional: https is tried first,
     * then http, for servers on a home network), then remembers the token.
     */
    suspend fun connect(address: String, user: String, password: String): Result<Server> = withContext(Dispatchers.IO) {
        runCatching {
            val salt = randomSalt()
            val token = md5(password + salt)
            val candidates = baseUrls(address)
            require(candidates.isNotEmpty()) { "That doesn't look like a server address" }
            var lastError: Throwable? = null
            for (base in candidates) {
                val trial = Server(base, user.trim(), token, salt, null)
                val pinged = runCatching { call(trial, "ping") }
                pinged.onSuccess { body ->
                    val server = trial.copy(type = body["type"].string())
                    prefs?.edit {
                        putString(K_URL, server.url)
                        putString(K_USER, server.user)
                        putString(K_TOKEN, server.token)
                        putString(K_SALT, server.salt)
                        putString(K_TYPE, server.type)
                    }
                    _server.value = server
                    flushPendingScrobbles()
                    return@runCatching server
                }
                lastError = pinged.exceptionOrNull()
            }
            throw lastError ?: IOException("Couldn't reach the server")
        }
    }

    fun disconnect() {
        prefs?.edit { clear() }
        _server.value = null
    }

    suspend fun albums(type: String = "newest", size: Int = 40, offset: Int = 0): List<Album> =
        get("getAlbumList2", "type" to type, "size" to size.toString(), "offset" to offset.toString())["albumList2"].obj()["album"].list().map(::album)

    suspend fun album(id: String): Pair<Album, List<Song>> {
        val a = get("getAlbum", "id" to id)["album"].obj()
        return album(a) to a["song"].list().map(::song)
    }

    suspend fun artists(): List<Artist> =
        get("getArtists")["artists"].obj()["index"].list().flatMap { it.obj()["artist"].list() }.map(::artist)

    suspend fun artist(id: String): Pair<Artist, List<Album>> {
        val a = get("getArtist", "id" to id)["artist"].obj()
        return artist(a) to a["album"].list().map(::album)
    }

    suspend fun playlists(): List<Playlist> =
        get("getPlaylists")["playlists"].obj()["playlist"].list().map(::playlist)

    suspend fun playlist(id: String): Pair<Playlist, List<Song>> {
        val p = get("getPlaylist", "id" to id)["playlist"].obj()
        return playlist(p) to p["entry"].list().map(::song)
    }

    /** What's starred on the server: the albums, artists and songs kept as favourites there. */
    suspend fun starred(): Results {
        val r = get("getStarred2")["starred2"].obj()
        return Results(r["artist"].list().map(::artist), r["album"].list().map(::album), r["song"].list().map(::song))
    }

    suspend fun search(query: String): Results {
        val r = get("search3", "query" to query, "artistCount" to "10", "albumCount" to "20", "songCount" to "50")["searchResult3"].obj()
        return Results(r["artist"].list().map(::artist), r["album"].list().map(::album), r["song"].list().map(::song))
    }

    suspend fun randomSongs(size: Int = 50): List<Song> =
        get("getRandomSongs", "size" to size.toString())["randomSongs"].obj()["song"].list().map(::song)

    /** One page of albums, in [sort] order, for the "All songs" page to walk through the library. */
    suspend fun albumPage(size: Int, offset: Int, sort: String = DEFAULT_ALBUM_SORT): List<Album> = albums(sort, size, offset)

    /**
     * Every song on [albums], read a few albums at a time so the server isn't flooded.
     * An album that fails is left out rather than failing the whole page.
     */
    suspend fun albumSongs(albums: List<Album>): List<Song> = coroutineScope {
        albums.chunked(ALBUMS_AT_ONCE).flatMap { batch ->
            batch.map { album ->
                async { runCatching { album(album.id).second }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }
    }

    /** Albums read at once when the whole library is listed. */
    private const val ALBUMS_AT_ONCE = 4

    /**
     * Tells the server a song is playing ([submission] false) or was played. A play that
     * can't be delivered — offline, or the server is unreachable — is kept and sent again
     * the next time the server answers, so an offline listen still counts there.
     */
    suspend fun scrobble(songId: String, timeMs: Long, submission: Boolean) {
        val server = _server.value ?: return
        val id = songId.removePrefix(PREFIX)
        val ok = runCatching { get("scrobble", "id" to id, "time" to timeMs.toString(), "submission" to submission.toString()) }
            .onFailure { Log.w(TAG, "scrobble failed", it) }
            .isSuccess
        if (ok) {
            // A now-playing call online is also the first moment a queued play can go out again.
            flushPendingScrobbles()
            return
        }
        if (!submission) return
        pendingLock.withLock { addPendingLocked(server, id, timeMs) }
    }

    /** Sends the plays kept while the server was unreachable; does nothing while a flush is already running. */
    fun flushPendingScrobbles() {
        val server = _server.value ?: return
        if (prefs == null || flushJob?.isActive == true) return
        flushJob = scope.launch {
            pendingLock.withLock {
                val key = serverKey(server)
                val kept = pendingNow()
                if (kept.isEmpty()) return@withLock
                val unsent = mutableListOf<PendingScrobble>()
                var failing = false
                for (play in kept) {
                    if (play.server != key || failing) { unsent += play; continue }
                    val sent = runCatching {
                        call(server, "scrobble", "id" to play.id, "time" to play.at.toString(), "submission" to "true")
                    }.isSuccess
                    if (!sent) { failing = true; unsent += play }
                }
                savePending(unsent)
            }
        }
    }

    private fun serverKey(s: Server) = "${s.url}|${s.user}"

    private fun pendingNow(): List<PendingScrobble> =
        prefs?.getString(K_PENDING, null)
            ?.let { runCatching { json.decodeFromString(pendingSerializer, it) }.getOrNull() }
            .orEmpty()

    private fun savePending(plays: List<PendingScrobble>) {
        prefs?.edit { putString(K_PENDING, json.encodeToString(pendingSerializer, plays)) }
    }

    private fun addPendingLocked(server: Server, id: String, at: Long) {
        val key = serverKey(server)
        val plays = pendingNow().toMutableList()
        if (plays.any { it.id == id && it.at == at && it.server == key }) return
        plays += PendingScrobble(id, at, key)
        savePending(plays.takeLast(MAX_PENDING_SCROBBLES))
    }

    /** The song's file as stored: no transcoding, so lossless stays lossless. */
    fun streamUrl(songId: String): String? {
        val s = _server.value ?: return null
        return url(s, "stream", "id" to songId.removePrefix(PREFIX), "format" to "raw").toString()
    }

    /** A credential-free cover address for a [Song.thumbnailUrl]. */
    fun coverRef(coverId: String?): String? = coverId?.takeIf { it.isNotBlank() }?.let { "$COVER_PREFIX$it" }

    fun isCoverRef(url: String?) = url?.startsWith(COVER_PREFIX) == true

    /** The real cover URL for a [coverRef], at [size] pixels, or the input unchanged. */
    fun resolveCover(url: String?, size: Int = 600): String? {
        if (!isCoverRef(url)) return url
        val s = _server.value ?: return null
        return url(s, "getCoverArt", "id" to url!!.removePrefix(COVER_PREFIX), "size" to size.toString()).toString()
    }

    /**
     * A [coverRef]'s picture, at [size] pixels, as this server sends it: null when no server is
     * connected, it can't be reached, or it has no picture to send. The one place a cover is
     * fetched from besides a downloaded file (see [com.opentune.data.covers.LocalCovers]).
     */
    suspend fun cover(ref: String?, size: Int = 600): ByteArray? = withContext(Dispatchers.IO) {
        val address = resolveCover(ref, size) ?: return@withContext null
        val response = runCatching {
            coverClient.newCall(Request.Builder().url(address).build()).execute()
        }.onFailure { Log.w(TAG, "Couldn't fetch a cover from the server", it) }.getOrNull() ?: return@withContext null
        response.use { r ->
            if (!r.isSuccessful) return@withContext null
            val type = r.header("Content-Type").orEmpty().lowercase()
            if (type.isNotEmpty() && !type.startsWith("image/")) return@withContext null
            val body = r.body ?: return@withContext null
            if (body.contentLength() > MAX_COVER_BYTES) return@withContext null
            body.bytes().takeIf { it.isNotEmpty() && it.size <= MAX_COVER_BYTES }
        }
    }

    /** The configured server's host, the only one covers are fetched from besides YouTube's. */
    fun host(): String? = _server.value?.url?.toHttpUrlOrNull()?.host

    // ---- Requests ---------------------------------------------------------------

    private suspend fun get(method: String, vararg params: Pair<String, String>): JsonObject = withContext(Dispatchers.IO) {
        val s = _server.value ?: throw IOException("No music server connected")
        call(s, method, *params)
    }

    private fun call(s: Server, method: String, vararg params: Pair<String, String>): JsonObject {
        val request = Request.Builder().url(url(s, method, *params)).build()
        val response = try {
            Http.client.newCall(request).execute()
        } catch (e: IOException) {
            // Kept so a song only the server can play is turned down with a word,
            // rather than starting a queue that can't play; the next answer clears it.
            _reachable.value = false
            throw e
        }
        response.use { r ->
            // It answered, so it's there, whatever it said; only no answer at all clears the flag.
            _reachable.value = true
            if (!r.isSuccessful) throw IOException("The server answered ${r.code}")
            return parse(r.body?.string().orEmpty())
        }
    }

    /** The `subsonic-response` body, or an exception carrying the server's own error. */
    internal fun parse(text: String): JsonObject {
        val root = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IOException("That isn't a Subsonic server")
        val body = root["subsonic-response"].obj()
        if (body["status"].string() != "ok") {
            val error = body["error"].obj()
            val message = error["message"].string() ?: "Request failed"
            throw IOException(if (error["code"].int() == 40) "Wrong username or password" else message)
        }
        return body
    }

    internal fun url(s: Server, method: String, vararg params: Pair<String, String>): HttpUrl {
        val base = s.url.toHttpUrlOrNull() ?: throw IOException("Bad server address")
        return base.newBuilder()
            .addPathSegment("rest")
            .addPathSegment(method)
            .addQueryParameter("u", s.user)
            .addQueryParameter("t", s.token)
            .addQueryParameter("s", s.salt)
            .addQueryParameter("v", API_VERSION)
            .addQueryParameter("c", CLIENT)
            .addQueryParameter("f", "json")
            .apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
    }

    /** Addresses to try for what was typed: as given, or https then http without a scheme. */
    internal fun baseUrls(address: String): List<String> {
        val trimmed = address.trim().trimEnd('/')
        if (trimmed.isEmpty()) return emptyList()
        val tries = if ("://" in trimmed) listOf(trimmed) else listOf("https://$trimmed", "http://$trimmed")
        return tries.mapNotNull { it.toHttpUrlOrNull()?.toString()?.trimEnd('/') }
    }

    internal fun md5(text: String): String =
        MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun randomSalt(): String {
        val bytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ---- Mapping ----------------------------------------------------------------

    internal fun song(e: JsonElement): Song {
        val o = e.obj()
        val seconds = o["duration"].long()
        return Song(
            videoId = PREFIX + o["id"].string().orEmpty(),
            title = o["title"].string().orEmpty(),
            artist = o["artist"].string().orEmpty(),
            thumbnailUrl = coverRef(o["coverArt"].string()),
            durationText = seconds?.let { com.opentune.data.model.durationTextOf(it * 1000) },
            albumName = o["album"].string(),
            addedAt = o["created"].string()?.let(::addedAtMillis),
        )
    }

    /** The server's `created` stamp, an ISO-8601 instant, as epoch milliseconds; null when unreadable. */
    private fun addedAtMillis(text: String): Long? =
        runCatching { java.time.OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()

    private fun album(e: JsonElement): Album {
        val o = e.obj()
        return Album(
            id = o["id"].string().orEmpty(),
            name = o["name"].string() ?: o["title"].string().orEmpty(),
            artist = o["artist"].string().orEmpty(),
            artistId = o["artistId"].string(),
            cover = coverRef(o["coverArt"].string()),
            songCount = o["songCount"].int() ?: 0,
            year = o["year"].int(),
        )
    }

    private fun artist(e: JsonElement): Artist {
        val o = e.obj()
        return Artist(o["id"].string().orEmpty(), o["name"].string().orEmpty(), coverRef(o["coverArt"].string()), o["albumCount"].int() ?: 0)
    }

    private fun playlist(e: JsonElement): Playlist {
        val o = e.obj()
        return Playlist(o["id"].string().orEmpty(), o["name"].string().orEmpty(), o["songCount"].int() ?: 0, coverRef(o["coverArt"].string()))
    }

    private fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

    /** Subsonic's JSON gives a lone child as an object rather than a one-item list. */
    private fun JsonElement?.list(): List<JsonElement> = when (this) {
        is JsonArray -> this
        is JsonObject -> listOf(this)
        else -> emptyList()
    }

    private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
    private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull

    private const val K_URL = "url"
    private const val K_USER = "user"
    private const val K_TOKEN = "token"
    private const val K_SALT = "salt"
    private const val K_TYPE = "type"
    private const val K_PENDING = "pending-plays"

    /** Plays kept for an offline stretch: the newest, so a long one can't grow without bound. */
    private const val MAX_PENDING_SCROBBLES = 500

    /** A picture larger than this isn't a cover this app keeps. */
    private const val MAX_COVER_BYTES = 8L * 1024 * 1024

    /**
     * The app's client with a shorter wait: a cover is one small picture per album, and the rows
     * under it are drawn as it arrives.
     */
    private val coverClient by lazy { Http.client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build() }
}
