package com.opentune.ui.server

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.download.ServerDownloads
import com.opentune.data.library.inServerOrder
import com.opentune.data.model.BrowseType
import com.opentune.data.model.ROW_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.UiState
import com.opentune.data.model.artworkAt
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.ErrorState
import com.opentune.ui.components.GlassIconButton
import com.opentune.ui.components.ItemCard
import com.opentune.ui.components.MessageState
import com.opentune.ui.components.PageHeader
import com.opentune.ui.components.SectionHeader
import com.opentune.ui.components.Shelf
import com.opentune.ui.components.ShelfPlaceholder
import com.opentune.ui.components.SongListItem
import com.opentune.ui.library.PlayButtons
import com.opentune.ui.rememberLoader
import com.opentune.ui.settings.ServerDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import com.opentune.ui.theme.AppIcons

/** Where the server pages lead. */
class ServerNav(
    val album: (String) -> Unit,
    val artist: (String) -> Unit,
    val playlist: (String) -> Unit,
    val artists: () -> Unit,
)

private class ServerHome(
    val newest: List<Subsonic.Album>,
    val frequent: List<Subsonic.Album>,
    val recent: List<Subsonic.Album>,
    val playlists: List<Subsonic.Playlist>,
)

/** Your own server's front page: search, new and favourite albums, playlists, artists. */
@Composable
fun ServerScreen(contentPadding: PaddingValues, actions: SongActions, nav: ServerNav, onBack: () -> Unit) {
    val context = LocalContext.current
    val server by Subsonic.server.collectAsState()
    val serverDownload by ServerDownloads.state.collectAsState()
    var connecting by remember { mutableStateOf(false) }
    if (connecting) ServerDialog(onDismiss = { connecting = false })
    val current = server
    if (current == null) {
        Column(Modifier.fillMaxSize().padding(contentPadding)) {
            PageHeader("Your music server", onBack = onBack)
            MessageState(
                ImageVector.vectorResource(AppIcons.Dns),
                "No server connected",
                Modifier.padding(top = 24.dp),
                message = "Stream your own FLAC and hi-res files from Navidrome, Gonic, Airsonic, Nextcloud Music or any Subsonic server.",
                action = { Button(onClick = { connecting = true }) { Text("Connect a server") } },
            )
        }
        return
    }

    val loader = rememberLoader("server:home:${current.url}:${current.user}") {
        ServerHome(
            newest = Subsonic.albums("newest"),
            frequent = runCatching { Subsonic.albums("frequent", 20) }.getOrDefault(emptyList()),
            recent = runCatching { Subsonic.albums("recent", 20) }.getOrDefault(emptyList()),
            playlists = runCatching { Subsonic.playlists() }.getOrDefault(emptyList()),
        )
    }
    val state by loader.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<Subsonic.Results?>(null) }
    LaunchedEffect(query) {
        if (query.isBlank()) { results = null; return@LaunchedEffect }
        delay(300)
        results = runCatching { Subsonic.search(query.trim()) }.getOrNull()
    }
    val scope = rememberCoroutineScope()

    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item {
            PageHeader("Your music server", onBack = onBack, actions = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassIconButton(ImageVector.vectorResource(AppIcons.Download), "Download every song on your server", {
                        ServerDownloads.start(context)
                    })
                    GlassIconButton(ImageVector.vectorResource(AppIcons.Shuffle), "Shuffle the whole server", {
                        scope.launch {
                            runCatching { Subsonic.randomSongs(100) }.getOrNull()?.takeIf { it.isNotEmpty() }
                                ?.let { actions.playAll(it, 0, false, "Your server") }
                        }
                    })
                    GlassIconButton(ImageVector.vectorResource(AppIcons.Logout), "Disconnect", { Subsonic.disconnect() })
                }
            })
        }
        item {
            Text(
                listOfNotNull(current.url.removePrefix("https://").removePrefix("http://"), current.type?.replaceFirstChar { it.uppercase() }, current.user).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        if (serverDownload.running || serverDownload.songsQueued > 0 || serverDownload.error != null) {
            item(key = "server-download") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val summary = when {
                        serverDownload.error != null -> com.opentune.i18n.Tr.f("Couldn't download from your server: {0}", serverDownload.error)
                        serverDownload.running && serverDownload.albumsTotal == 0 -> com.opentune.i18n.Tr.t("Finding every song on your server…")
                        serverDownload.running -> com.opentune.i18n.Tr.f(
                            "{0} songs queued · {1} of {2} albums",
                            serverDownload.songsQueued, serverDownload.albumsDone, serverDownload.albumsTotal,
                        )
                        else -> com.opentune.i18n.Tr.f("{0} songs queued for download", serverDownload.songsQueued)
                    }
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (serverDownload.running) {
                        TextButton(onClick = { ServerDownloads.stop() }) { Text(com.opentune.ui.theme.tr("Stop")) }
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                query, { query = it },
                placeholder = { Text("Search your server") },
                leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Search), null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        val found = results
        if (found != null) {
            if (found.albums.isNotEmpty()) item(key = "s-albums") { AlbumShelf("Albums", found.albums, nav) }
            if (found.artists.isNotEmpty()) item(key = "s-artists") { ArtistShelf("Artists", found.artists, nav) }
            if (found.songs.isNotEmpty()) {
                item(key = "s-songs") { SectionHeader("Songs") }
                songRows(found.songs, actions, "Search")
            }
            if (found.albums.isEmpty() && found.artists.isEmpty() && found.songs.isEmpty()) {
                item { MessageState(ImageVector.vectorResource(AppIcons.Search), "Nothing found", message = com.opentune.i18n.Tr.f("Nothing on your server matches \"{0}\".", query)) }
            }
            return@LazyColumn
        }
        when (val s = state) {
            is UiState.Loading -> items(3) { ShelfPlaceholder() }
            is UiState.Error -> item { ErrorState(s.message, onRetry = { loader.reload() }, modifier = Modifier.padding(top = 24.dp)) }
            is UiState.Success -> {
                val home = s.data
                if (home.newest.isNotEmpty()) item(key = "newest") { AlbumShelf("Recently added", home.newest, nav) }
                if (home.frequent.isNotEmpty()) item(key = "frequent") { AlbumShelf("Most played", home.frequent, nav) }
                if (home.recent.isNotEmpty()) item(key = "recent") { AlbumShelf("Played lately", home.recent, nav) }
                item(key = "artists") { ServerRow(ImageVector.vectorResource(AppIcons.Person), "Artists", "Everyone on your server", null, onClick = nav.artists) }
                if (home.playlists.isNotEmpty()) {
                    item(key = "pl-header") { SectionHeader("Playlists") }
                    items(home.playlists, key = { "pl:${it.id}" }) { p ->
                        ServerRow(ImageVector.vectorResource(AppIcons.QueueMusic), p.name, com.opentune.i18n.Tr.f("{0} songs", p.songCount), p.cover) { nav.playlist(p.id) }
                    }
                }
            }
        }
    }
}

@Composable
fun ServerAlbumScreen(id: String, contentPadding: PaddingValues, actions: SongActions, onBack: () -> Unit, onArtist: (String) -> Unit) {
    val loader = rememberLoader("server:album:$id") { Subsonic.album(id) }
    val state by loader.state.collectAsState()
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        when (val s = state) {
            is UiState.Loading -> item { PageHeader("", onBack = onBack) }
            is UiState.Error -> {
                item { PageHeader("", onBack = onBack) }
                item { ErrorState(s.message, onRetry = { loader.reload() }) }
            }
            is UiState.Success -> {
                val (album, songs) = s.data
                item { PageHeader(album.name, onBack = onBack) }
                item {
                    Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Artwork(album.cover.artworkAt(600), Modifier.size(132.dp), MaterialTheme.shapes.large)
                        Column(Modifier.padding(start = 16.dp)) {
                            Text(
                                album.artist,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(enabled = album.artistId != null) { album.artistId?.let(onArtist) },
                            )
                            Text(
                                listOfNotNull(album.year?.toString(), com.opentune.i18n.Tr.f("{0} songs", songs.size)).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                item {
                    PlayButtons(
                        onPlay = { actions.playAll(songs, 0, false, album.name) },
                        onShuffle = { actions.playAll(songs, 0, true, album.name) },
                        showPause = actions.queueSource == album.name && actions.currentVideoId != null && actions.isSounding,
                        onToggle = if (actions.queueSource == album.name && actions.currentVideoId != null) actions.togglePlayPause else null,
                        busy = actions.queueSource == album.name && actions.currentVideoId != null && actions.isPlaying && !actions.isSounding,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                songRows(songs, actions, album.name)
            }
        }
    }
}

@Composable
fun ServerPlaylistScreen(id: String, contentPadding: PaddingValues, actions: SongActions, onBack: () -> Unit) {
    val loader = rememberLoader("server:playlist:$id") { Subsonic.playlist(id) }
    val state by loader.state.collectAsState()
    var query by rememberSaveable(id) { mutableStateOf("") }
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        when (val s = state) {
            is UiState.Loading -> item { PageHeader("", onBack = onBack) }
            is UiState.Error -> {
                item { PageHeader("", onBack = onBack) }
                item { ErrorState(s.message, onRetry = { loader.reload() }) }
            }
            is UiState.Success -> {
                val (playlist, songs) = s.data
                item { PageHeader(playlist.name, onBack = onBack) }
                item {
                    PlayButtons(
                        onPlay = { actions.playAll(songs, 0, false, playlist.name) },
                        onShuffle = { actions.playAll(songs, 0, true, playlist.name) },
                        showPause = actions.queueSource == playlist.name && actions.currentVideoId != null && actions.isSounding,
                        onToggle = if (actions.queueSource == playlist.name && actions.currentVideoId != null) actions.togglePlayPause else null,
                        busy = actions.queueSource == playlist.name && actions.currentVideoId != null && actions.isPlaying && !actions.isSounding,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    )
                }
                item { com.opentune.ui.browse.ListSearchField(query, { query = it }, { query = "" }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                songRows(songs.filter { it.title.contains(query.trim(), true) || it.artist.contains(query.trim(), true) }, actions, playlist.name)
            }
        }
    }
}

@Composable
fun ServerArtistScreen(id: String, contentPadding: PaddingValues, nav: ServerNav, onBack: () -> Unit) {
    val loader = rememberLoader("server:artist:$id") { Subsonic.artist(id) }
    val state by loader.state.collectAsState()
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        when (val s = state) {
            is UiState.Loading -> item { PageHeader("", onBack = onBack) }
            is UiState.Error -> {
                item { PageHeader("", onBack = onBack) }
                item { ErrorState(s.message, onRetry = { loader.reload() }) }
            }
            is UiState.Success -> {
                val (artist, albums) = s.data
                item { PageHeader(artist.name, onBack = onBack) }
                items(albums, key = { it.id }) { a ->
                    ServerRow(null, a.name, listOfNotNull(a.year?.toString(), com.opentune.i18n.Tr.f("{0} songs", a.songCount)).joinToString(" · "), a.cover) { nav.album(a.id) }
                }
            }
        }
    }
}

@Composable
fun ServerArtistsScreen(contentPadding: PaddingValues, nav: ServerNav, onBack: () -> Unit) {
    val loader = rememberLoader("server:artists") { Subsonic.artists() }
    val state by loader.state.collectAsState()
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item { PageHeader(com.opentune.ui.theme.tr("Artists"), onBack = onBack) }
        when (val s = state) {
            is UiState.Loading -> items(3) { ShelfPlaceholder() }
            is UiState.Error -> item { ErrorState(s.message, onRetry = { loader.reload() }) }
            is UiState.Success -> items(s.data, key = { it.id }) { a ->
                ServerRow(ImageVector.vectorResource(AppIcons.Person), a.name, com.opentune.i18n.Tr.f("{0} albums", a.albumCount), a.cover, round = true) { nav.artist(a.id) }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.songRows(songs: List<Song>, actions: SongActions, source: String) {
    itemsIndexed(songs, key = { i, s -> "$i:${s.videoId}" }) { i, song ->
        SongListItem(
            song = song,
            onClick = { actions.playAll(songs, i, false, source) },
            isCurrent = song.videoId == actions.currentVideoId,
            isPlaying = actions.isPlaying,
            onPlayNext = { actions.playNext(song) },
            onAddToQueue = { actions.addToQueue(song) },
        )
    }
}

/**
 * Every song on the connected server, for Home's "All songs" entry: the albums are walked
 * a page at a time in the server's own order — the list reads as the server lists it, and
 * nothing is re-ordered for it — and each page's songs are added as it arrives, so a
 * library of any size opens at once and fills in as the list is scrolled.
 *
 * The list is kept as it was last read ([ServerSongsCache]), so with the server unreachable
 * the page still opens on the same songs; with nothing kept, the phone's own downloads stand
 * in. A song that isn't downloaded can be tapped, and says it needs the server.
 */
@Composable
fun ServerSongsScreen(contentPadding: PaddingValues, actions: SongActions, onBack: () -> Unit) {
    val context = LocalContext.current
    val server by Subsonic.server.collectAsState()
    val current = server
    var connecting by remember { mutableStateOf(false) }
    if (connecting) ServerDialog(onDismiss = { connecting = false })
    val key = current?.let { "${it.url}|${it.user}" }
    // The server's list as it was last read, and the phone's own songs, which stand in
    // when there's no server to ask, or nothing of its list was kept.
    var kept by remember(key) { mutableStateOf<List<Song>>(emptyList()) }
    LaunchedEffect(key) { kept = key?.let { com.opentune.data.library.ServerSongsCache.read(it) }.orEmpty() }
    val downloaded by com.opentune.data.download.Downloads.done.collectAsState(emptyList())
    // The phone's own songs, in the server's order where its list is kept: the same source
    // and the same order the Downloads page uses (see inServerOrder).
    val local = remember(downloaded, kept) {
        downloaded.sortedByDescending { it.addedAt }.map { it.song.toSong() }.inServerOrder(kept) { it.videoId }
    }

    var songs by remember(key) { mutableStateOf<List<Song>>(emptyList()) }
    var page by remember(key) { androidx.compose.runtime.mutableIntStateOf(0) }
    // A server is connected: its first page is already on its way.
    var loading by remember(key) { mutableStateOf(current != null) }
    var done by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var retry by remember(key) { androidx.compose.runtime.mutableIntStateOf(0) }
    // The whole library's count, read from every album on the server rather than from the
    // albums this page has walked so far: it is the number Home shows, and it doesn't grow
    // as more of the list loads or change from one visit to the next.
    var total by remember(key) { mutableStateOf<Int?>(null) }
    LaunchedEffect(key) {
        total = if (current == null) null else runCatching { com.opentune.ui.libraryhome.LibraryData.stats().songs }.getOrNull()
    }
    var sort by rememberSaveable(key) { mutableStateOf(SongSort.SERVER) }
    // The chosen field's direction: tapping the chosen one again turns it around.
    var sortAscending by rememberSaveable(key) { mutableStateOf(true) }
    var sortOpen by remember { mutableStateOf(false) }
    // What the page lists: the server's own list once any of it has arrived. Offline, the
    // list kept from the last read in the server's order, with every song on this phone the
    // kept list doesn't name added after it — so nothing downloaded is missing, and the kept
    // songs that aren't downloaded still show (a tap says they need the server). Only the
    // chosen order re-sorts it.
    val listed = when {
        songs.isNotEmpty() -> songs
        kept.isNotEmpty() -> (kept + local).distinctBy { it.videoId }
        else -> local
    }
    val shown = remember(listed, sort, sortAscending) { listed.sortedFor(sort, sortAscending) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()

    LaunchedEffect(key, page, retry) {
        if (current == null) return@LaunchedEffect
        loading = true
        error = null
        runCatching {
            // The server's own order; see SongSort.SERVER.
            val albums = Subsonic.albumPage(PAGE, page * PAGE, Subsonic.DEFAULT_ALBUM_SORT)
            if (albums.isEmpty()) {
                done = true
            } else {
                val found = Subsonic.albumSongs(albums)
                val next = if (page == 0) found.distinctBy { it.videoId } else (songs + found).distinctBy { it.videoId }
                songs = next
                key?.let { com.opentune.data.library.ServerSongsCache.keep(it, next) }
                if (albums.size < PAGE) done = true
            }
        }.onFailure { error = it.message }
        loading = false
    }
    // Near the end, the next page of albums is read (once per page of songs that arrived).
    LaunchedEffect(songs.size, done) {
        if (done || loading || songs.isEmpty()) return@LaunchedEffect
        var asked = false
        androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex }
            .collect { first ->
                if (!asked && !loading && first + PAGE_ROWS >= songs.size - PAGE_ROWS) {
                    asked = true
                    page++
                }
            }
    }

    LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item {
            PageHeader(com.opentune.ui.theme.tr("All songs"), onBack = onBack, actions = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box {
                        GlassIconButton(ImageVector.vectorResource(AppIcons.Sort), "Sort these songs", { sortOpen = true })
                        androidx.compose.material3.DropdownMenu(sortOpen, { sortOpen = false }) {
                            SongSort.entries.forEach { option ->
                                val chosen = option == sort
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Text(
                                            // The arrow on the chosen field says which way it runs now.
                                            option.label + if (chosen) (if (sortAscending) " ↑" else " ↓") else "",
                                            color = if (chosen) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        if (chosen) sortAscending = !sortAscending
                                        else {
                                            sort = option
                                            sortAscending = option.ascendingByDefault
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (current != null) GlassIconButton(ImageVector.vectorResource(AppIcons.Download), "Download every song on your server", {
                        ServerDownloads.start(context)
                    })
                }
            })
        }
        item {
            Text(
                listOfNotNull(
                    current?.type?.replaceFirstChar { it.uppercase() } ?: "Your server",
                    current?.url?.removePrefix("https://")?.removePrefix("http://"),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        item {
            Text(
                when {
                    current == null ->
                        if (listed.isEmpty()) "No server connected" else "No server connected — showing your downloads"
                    songs.isEmpty() && loading -> "Reading your server…"
                    // The server couldn't be read: the kept list (or the downloads) is what's here.
                    songs.isEmpty() && kept.isNotEmpty() -> com.opentune.i18n.Tr.f("Offline — your server's list as last read ({0} songs)", listed.size)
                    songs.isEmpty() -> com.opentune.i18n.Tr.t("Offline — showing your downloads")
                    else -> com.opentune.i18n.Tr.f("{0} songs", total ?: songs.size)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        if (current == null || (error != null && songs.isEmpty())) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        error ?: "Connect your music server to read every song on it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (current == null) Button(onClick = { connecting = true }) { Text("Connect") }
                }
            }
        }
        error?.takeIf { songs.isNotEmpty() }?.let { message ->
            item { ErrorState(message, onRetry = { retry++ }, modifier = Modifier.padding(top = 12.dp)) }
        }
        songRows(shown, actions, "All songs")
        if (loading && songs.isNotEmpty()) item(key = "loading-more") {
            Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** Albums asked for per page on the All songs page. */
private const val PAGE = 40
/** Rows from the end where the next page of albums is read. */
private const val PAGE_ROWS = 15

/**
 * Every album on the connected server, for Home's Albums entry: read a page at a time, in
 * the server's own order unless another is chosen from the sort button, and drawn as a list
 * or a grid as chosen. The count at the top is the library's own, from
 * [com.opentune.ui.libraryhome.LibraryData], not how many of them have loaded.
 */
@Composable
fun ServerAlbumsScreen(contentPadding: PaddingValues, onOpenAlbum: (String) -> Unit, onBack: () -> Unit) {
    val server by Subsonic.server.collectAsState()
    val current = server
    if (current == null) {
        Column(Modifier.fillMaxSize().padding(contentPadding)) {
            PageHeader(com.opentune.ui.theme.tr("Albums"), onBack = onBack)
            MessageState(
                ImageVector.vectorResource(AppIcons.Dns),
                "No server connected",
                Modifier.padding(top = 24.dp),
                message = "Connect your music server to see its albums here.",
            )
        }
        return
    }
    val key = "${current.url}|${current.user}"
    var albums by remember(key) { mutableStateOf<List<Subsonic.Album>>(emptyList()) }
    var page by remember(key) { androidx.compose.runtime.mutableIntStateOf(0) }
    var loading by remember(key) { mutableStateOf(true) }
    var done by remember(key) { mutableStateOf(false) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var retry by remember(key) { androidx.compose.runtime.mutableIntStateOf(0) }
    var total by remember(key) { mutableStateOf<Int?>(null) }
    // How the page is laid out, and the order the server is asked for: both remembered between
    // visits, and neither touches the server's own order until another is chosen.
    var layout by rememberSaveable(key) { mutableStateOf(AlbumLayout.LIST) }
    var sort by rememberSaveable(key) { mutableStateOf(AlbumSort.SERVER) }
    var sortOpen by remember { mutableStateOf(false) }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(key) { total = runCatching { com.opentune.ui.libraryhome.LibraryData.stats().albums }.getOrNull() }
    // A new order is a new list: it starts again from its first page.
    LaunchedEffect(sort) {
        albums = emptyList()
        page = 0
        done = false
    }
    LaunchedEffect(key, page, sort, retry) {
        if (done) return@LaunchedEffect
        loading = true
        runCatching { Subsonic.albumPage(PAGE, page * PAGE, sort.api) }
            .onSuccess { found ->
                if (found.isEmpty()) {
                    done = true
                } else {
                    albums = (albums + found).distinctBy { it.id }
                    if (found.size < PAGE) done = true
                }
                error = null
            }
            .onFailure { error = it.message }
        loading = false
    }
    LaunchedEffect(albums.size, done) {
        if (done || loading || albums.isEmpty()) return@LaunchedEffect
        var asked = false
        androidx.compose.runtime.snapshotFlow { listState.firstVisibleItemIndex }
            .collect { first ->
                if (!asked && !loading && first + PAGE_ROWS >= albums.size - PAGE_ROWS) {
                    asked = true
                    page++
                }
            }
    }
    LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item {
            PageHeader(com.opentune.ui.theme.tr("Albums"), onBack = onBack, actions = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassIconButton(
                        ImageVector.vectorResource(if (layout == AlbumLayout.LIST) AppIcons.GridView else AppIcons.ViewList),
                        if (layout == AlbumLayout.LIST) "Show the albums as a grid" else "Show the albums as a list",
                        { layout = if (layout == AlbumLayout.LIST) AlbumLayout.GRID else AlbumLayout.LIST },
                    )
                    Box {
                        GlassIconButton(ImageVector.vectorResource(AppIcons.Sort), "Sort these albums", { sortOpen = true })
                        androidx.compose.material3.DropdownMenu(sortOpen, { sortOpen = false }) {
                            AlbumSort.entries.forEach { option ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = {
                                        Text(
                                            option.label,
                                            color = if (option == sort) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = { sort = option; sortOpen = false },
                                )
                            }
                        }
                    }
                }
            })
        }
        item {
            Text(
                when {
                    albums.isEmpty() && loading -> "Reading your server…"
                    else -> com.opentune.i18n.Tr.f("{0} albums", total ?: albums.size)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }
        error?.let { message -> item { ErrorState(message, onRetry = { retry++ }) } }
        if (layout == AlbumLayout.GRID) {
            items(albums.chunked(GRID_COLUMNS), key = { row -> "row:${row.first().id}" }) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row.forEach { a ->
                        AlbumGridCard(a, Modifier.weight(1f)) { onOpenAlbum(a.id) }
                    }
                    repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            items(albums, key = { it.id }) { a ->
                ServerRow(
                    null,
                    a.name,
                    listOfNotNull(a.year?.toString(), com.opentune.i18n.Tr.f("{0} songs", a.songCount)).joinToString(" · "),
                    a.cover,
                ) { onOpenAlbum(a.id) }
            }
        }
        if (loading && albums.isNotEmpty()) item(key = "loading-more") {
            Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** Albums across the grid layout's rows. */
private const val GRID_COLUMNS = 3

/** One album in the grid: its cover, its name and who made it. */
@Composable
private fun AlbumGridCard(album: Subsonic.Album, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(4.dp)) {
        Artwork(
            album.cover.artworkAt(com.opentune.data.model.CARD_ART_PX),
            Modifier.fillMaxWidth().aspectRatio(1f),
            MaterialTheme.shapes.medium,
            placeholder = ImageVector.vectorResource(AppIcons.Album),
        )
        Text(
            album.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        Text(
            album.artist,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


@Composable
private fun AlbumShelf(title: String, albums: List<Subsonic.Album>, nav: ServerNav) {
    Shelf(title = title, items = albums) { a ->
        ItemCard(a.name, a.artist, a.cover, BrowseType.ALBUM, onClick = { nav.album(a.id) })
    }
}

@Composable
private fun ArtistShelf(title: String, artists: List<Subsonic.Artist>, nav: ServerNav) {
    Shelf(title = title, items = artists) { a ->
        ItemCard(a.name, com.opentune.i18n.Tr.f("{0} albums", a.albumCount), a.cover, BrowseType.ARTIST, onClick = { nav.artist(a.id) })
    }
}

@Composable
private fun ServerRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    title: String,
    subtitle: String,
    cover: String?,
    round: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(
            cover.artworkAt(ROW_ART_PX),
            Modifier.size(52.dp),
            if (round) CircleShape else MaterialTheme.shapes.small,
            placeholder = icon ?: ImageVector.vectorResource(AppIcons.QueueMusic),
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
