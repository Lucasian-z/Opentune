package com.opentune.ui.libraryhome

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.opentune.ui.theme.Text

/** A page's rows of albums: recently added, recently played, and what's played most. */
@Composable
fun DiscoverScreen(
    contentPadding: PaddingValues,
    actions: SongActions,
    onOpenAlbum: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val server by Subsonic.server.collectAsState()
    val key = server?.let { "${it.url}|${it.user}" } ?: "local"
    val loader = rememberLoader("library:discover:$key") { LibraryData.discover() }
    val state by loader.state.collectAsState()
    val refreshing by loader.refreshing.collectAsState()
    val pill = rememberTabPill()
    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        com.opentune.ui.TabEvents.reselected.collect { route ->
            if (route != "discover") return@collect
            listState.animateScrollToItem(0)
            loader.reload(keepContent = true)
        }
    }

    MarkRefreshBox(isRefreshing = refreshing, onRefresh = { loader.reload(keepContent = true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            item(key = "header") { Header(pill, onOpenSettings) }
            when (val s = state) {
                is UiState.Loading -> items(4, key = { "ph$it" }) { ShelfPlaceholder() }
                is UiState.Error -> item(key = "error") { ErrorState(s.message, onRetry = { loader.reload() }, modifier = Modifier.padding(top = 24.dp)) }
                is UiState.Success -> {
                    val d = s.data
                    if (d.offline) item(key = "offline") { LibraryHint("没有连上 Navidrome，先显示已下载的内容和本机的播放记录。") }
                    albumSection("最近添加 · 专辑", d.newAlbums, onOpenAlbum)
                    songSection("最近添加 · 歌曲", d.newSongs.take(8), actions, "最近添加")
                    albumSection("最近播放 · 专辑", d.playedAlbums, onOpenAlbum)
                    songSection("最近播放 · 歌曲", d.playedSongs.take(8), actions, "最近播放")
                    albumSection("最常播放 · 专辑", d.topAlbums, onOpenAlbum)
                    songSection("最常播放 · 歌曲", d.topSongs.take(8), actions, "最常播放")
                    songSection("随机推荐", d.randomSongs.take(10), actions, "随机推荐")
                    if (d.newAlbums.isEmpty() && d.newSongs.isEmpty() && d.playedSongs.isEmpty() && d.topSongs.isEmpty() && d.randomSongs.isEmpty()) {
                        item(key = "empty") { LibraryHint("还没有可以显示的推荐。在设置里连接你的 Navidrome 服务器试试。") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(pill: com.opentune.ui.components.TabPillSpec, onOpenSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
            .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "发现",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TabPillSlot(pill, onOpenSettings, buttons = 0)
    }
}

/** A sideways row of albums under [title]; nothing at all when the row is empty. */
private fun androidx.compose.foundation.lazy.LazyListScope.albumSection(
    title: String,
    albums: List<Subsonic.Album>,
    onOpenAlbum: (String) -> Unit,
) {
    if (albums.isEmpty()) return
    item(key = "album:$title") {
        Column(Modifier.padding(bottom = 6.dp)) {
            SectionHeader(title)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(albums, key = { "album:$title:${it.id}" }) { album ->
                    LibraryAlbumCard(album) { onOpenAlbum(album.id) }
                }
            }
        }
    }
}

/** A short list of songs under [title]; nothing at all when it's empty. */
private fun androidx.compose.foundation.lazy.LazyListScope.songSection(
    title: String,
    songs: List<Song>,
    actions: SongActions,
    source: String,
) {
    if (songs.isEmpty()) return
    item(key = "songs-title:$title") { SectionHeader(title) }
    librarySongRows(songs, actions, source)
}
