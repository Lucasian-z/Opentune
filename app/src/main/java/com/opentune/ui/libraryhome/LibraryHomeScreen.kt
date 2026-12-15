package com.opentune.ui.libraryhome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.model.Song
import com.opentune.data.model.UiState
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.ErrorState
import com.opentune.ui.components.MarkRefreshBox
import com.opentune.ui.components.PageHeader
import com.opentune.ui.components.SectionHeader
import com.opentune.ui.components.ShelfPlaceholder
import com.opentune.ui.components.TabPillSlot
import com.opentune.ui.components.rememberTabPill
import com.opentune.ui.rememberLoader
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import kotlinx.coroutines.launch

/**
 * Home, as the library: how much music there is, the four ways into it, favourites,
 * and the playlists. Read from the connected Navidrome (or other Subsonic) server;
 * without it, from what's downloaded on this phone.
 */
@Composable
fun LibraryHomeScreen(
    contentPadding: PaddingValues,
    actions: SongActions,
    onOpenSettings: () -> Unit,
    onOpenSongs: () -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenArtists: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenFavourites: () -> Unit,
    onOpenServer: () -> Unit,
    onOpenPlaylist: (LibraryData.PlaylistItem) -> Unit,
) {
    val server by Subsonic.server.collectAsState()
    // One page per server, so signing in to another shows its library and not the last one's.
    val key = server?.let { "${it.url}|${it.user}" } ?: "local"
    // What the phone itself holds is shown first — no waiting on the server, which is
    // asked in the background and takes the page over when it answers.
    val loader = rememberLoader("library:home:$key", saved = { LibraryData.localOverview() }) { LibraryData.overview() }
    val state by loader.state.collectAsState()
    val refreshing by loader.refreshing.collectAsState()
    val scope = rememberCoroutineScope()
    // Registered at the page's top, not in a list item, so scrolling never takes the pill's set away.
    val pill = rememberTabPill()
    val listState = rememberLazyListState()
    val refresh: () -> Unit = {
        LibraryData.invalidateStats()
        loader.reload(keepContent = true)
    }
    LaunchedEffect(listState, key) {
        com.opentune.ui.TabEvents.reselected.collect { route ->
            if (route != "home") return@collect
            listState.animateScrollToItem(0)
            refresh()
        }
    }
    /// A playlist's songs are read when Play asks for them, so a listing doesn't load every song.
    val playPlaylist: (LibraryData.PlaylistItem, Boolean) -> Unit = remember(actions) {
        { item, shuffle ->
            scope.launch {
                val songs = runCatching {
                    if (item.onServer) Subsonic.playlist(item.id).second else com.opentune.data.library.LibraryStore.playlist(item.id)?.songs?.map { it.toSong() }.orEmpty()
                }.getOrDefault(emptyList())
                if (songs.isEmpty()) com.opentune.data.Pills.info("这个歌单里还没有歌曲")
                else actions.playAll(songs, 0, shuffle, item.name)
            }
        }
    }

    MarkRefreshBox(isRefreshing = refreshing, onRefresh = refresh, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            item(key = "header") {
                val overview = (state as? UiState.Success)?.data
                val subtitle = when {
                    overview == null -> null
                    overview.offline -> "离线 · " + songsLabel(overview.stats.songs)
                    else -> songsLabel(overview.stats.songs)
                }
                Header(subtitle, pill, onOpenSettings)
            }
            when (val s = state) {
                is UiState.Loading -> {
                    item(key = "entries-loading") { Spacer(Modifier.height(8.dp)) }
                    items(3, key = { "ph$it" }) { ShelfPlaceholder() }
                }
                is UiState.Error -> item(key = "error") {
                    ErrorState(s.message, onRetry = { loader.reload() }, modifier = Modifier.padding(top = 24.dp))
                }
                is UiState.Success -> {
                    val overview = s.data
                    item(key = "entries") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                LibraryEntryTile(ImageVector.vectorResource(AppIcons.MusicNote), "歌曲", Modifier.weight(1f), onOpenSongs)
                                LibraryEntryTile(ImageVector.vectorResource(AppIcons.Album), "专辑", Modifier.weight(1f), onOpenAlbums)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                LibraryEntryTile(ImageVector.vectorResource(AppIcons.Person), "艺术家", Modifier.weight(1f), onOpenArtists)
                                LibraryEntryTile(ImageVector.vectorResource(AppIcons.Download), "下载管理", Modifier.weight(1f), onOpenDownloads)
                            }
                        }
                    }
                    if (overview.offline) item(key = "offline") { ServerHint(onOpenServer) }
                    item(key = "favourites") {
                        FavouritesCard(
                            favourites = overview.favourites,
                            onClick = onOpenFavourites,
                            onPlay = { actions.playAll(overview.favourites, 0, false, "我的收藏") },
                        )
                    }
                    item(key = "playlists-title") {
                        SectionHeader("我的歌单", action = {
                            Text(
                                "${overview.playlists.size} 个歌单",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        })
                    }
                    if (overview.playlists.isEmpty()) {
                        item(key = "no-playlists") { LibraryHint("服务器上还没有歌单，或在设置里连接你的 Navidrome。") }
                    } else {
                        items(overview.playlists, key = { "pl:${it.onServer}:${it.id}" }) { item ->
                            LibraryPlaylistRow(
                                item = item,
                                onClick = { onOpenPlaylist(item) },
                                onPlay = { playPlaylist(item, false) },
                                onShuffle = { playPlaylist(item, true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(subtitle: String?, pill: com.opentune.ui.components.TabPillSpec, onOpenSettings: () -> Unit) {
    // The recogniser's place in the tab pill is taken by nothing here; the pill itself (the
    // page's buttons and the account) is drawn over the page by the app shell.
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "资料库",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        TabPillSlot(pill, onOpenSettings, buttons = 0)
    }
}

/** No server, or it can't be reached: what's here is the phone's own downloads. */
@Composable
private fun ServerHint(onOpenServer: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(ImageVector.vectorResource(AppIcons.Dns), null, Modifier.width(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "没有连上 Navidrome，先显示已下载的内容。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Button(onClick = onOpenServer) { Text("连接") }
    }
}

/** The favourites page, opened from Home's card: the server's starred songs and the ones liked here. */
@Composable
fun FavouritesScreen(contentPadding: PaddingValues, actions: SongActions, onBack: () -> Unit) {
    val loader = rememberLoader("library:favourites") { LibraryData.favourites() }
    val state by loader.state.collectAsState()
    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item { PageHeader("我的收藏", onBack = onBack) }
        when (val s = state) {
            is UiState.Loading -> items(6) { ShelfPlaceholder() }
            is UiState.Error -> item { ErrorState(s.message, onRetry = { loader.reload() }) }
            is UiState.Success -> {
                if (s.data.isEmpty()) item { LibraryHint("还没有收藏的歌曲。") }
                librarySongRows(s.data, actions, "我的收藏")
            }
        }
    }
}
