package com.opentune.ui.libraryhome

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.model.ROW_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.data.settings.AppSettings
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.SongListItem
import com.opentune.ui.components.TabPillSlot
import com.opentune.ui.components.rememberTabPill
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import kotlinx.coroutines.delay

/**
 * Search, over the connected server (or the phone's downloads when there's none): a
 * field, the kind of thing looked for, and the searches made before.
 */
@Composable
fun LibrarySearchScreen(
    contentPadding: PaddingValues,
    actions: SongActions,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.SONGS.name) }
    var found by remember { mutableStateOf<Subsonic.Results?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val recent by AppSettings.recentSearches.collectAsState()
    val focus = LocalFocusManager.current
    val field = remember { FocusRequester() }
    val pill = rememberTabPill()
    val listState = rememberLazyListState()
    val selected = LibraryFilter.entries.firstOrNull { it.name == filter } ?: LibraryFilter.SONGS
    // What's typed is searched as it settles, the way the server's own search does.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            found = null
            error = null
            return@LaunchedEffect
        }
        delay(280)
        loading = true
        val result = runCatching { LibraryData.search(q) }
        result.onSuccess { found = it; error = null }.onFailure { error = it.message ?: "搜索失败" }
        loading = false
    }
    // The Search tab tapped again: the cursor goes back into the field.
    LaunchedEffect(Unit) {
        com.opentune.ui.search.SearchFocus.requests.collect {
            listState.scrollToItem(0)
            runCatching { field.requestFocus() }
        }
    }
    LaunchedEffect(Unit) {
        com.opentune.ui.TabEvents.reselected.collect { route ->
            if (route != "search") return@collect
            listState.animateScrollToItem(0)
            runCatching { field.requestFocus() }
        }
    }
    val submit: () -> Unit = {
        val q = query.trim()
        if (q.isNotEmpty()) AppSettings.addRecentSearch(q)
        focus.clearFocus()
    }

    LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            Row(
                Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    "搜索",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TabPillSlot(pill, onOpenSettings, buttons = 0)
            }
        }
        item(key = "field") {
            TextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索歌曲、专辑、艺术家…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Search), null, Modifier.size(22.dp)) },
                trailingIcon = if (query.isNotEmpty()) {
                    { IconButton(onClick = { query = "" }) { Icon(ImageVector.vectorResource(AppIcons.Close), "清除", Modifier.size(20.dp)) } }
                } else null,
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(field),
            )
        }
        item(key = "filters") {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LibraryFilter.entries.forEach { f ->
                    FilterChip(
                        selected = f == selected,
                        onClick = { filter = f.name },
                        label = { Text(f.label) },
                        shape = CircleShape,
                    )
                }
            }
        }
        val q = query.trim()
        if (q.isEmpty()) {
            if (recent.isNotEmpty()) {
                item(key = "recent-title") {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("最近搜索", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        TextButton(onClick = { AppSettings.clearRecentSearches() }) { Text("清除") }
                    }
                }
                items(recent, key = { "r:$it" }) { entry ->
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            query = entry
                            runCatching { field.requestFocus() }
                        }.padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            ImageVector.vectorResource(AppIcons.History),
                            null,
                            Modifier.size(22.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(entry, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        IconButton(onClick = { AppSettings.removeRecentSearch(entry) }) {
                            Icon(ImageVector.vectorResource(AppIcons.Close), "删除这条搜索", Modifier.size(20.dp))
                        }
                    }
                }
            } else {
                item(key = "hint") { LibraryHint("输入歌名、专辑或艺术家，在资料库里搜索。") }
            }
        } else {
            error?.let { message ->
                item(key = "error") { LibraryHint("搜索失败：$message") }
            }
            val results = found
            if (results == null) {
                if (loading) item(key = "loading") { LibraryHint("正在搜索…") }
            } else {
                when (selected) {
                    LibraryFilter.SONGS -> if (results.songs.isEmpty()) {
                        item(key = "no-songs") { LibraryHint("没有找到「$q」相关的歌曲。") }
                    } else {
                        itemsIndexed(results.songs, key = { _, s -> "s:${s.videoId}" }) { i, song ->
                            SongRow(song, results.songs, i, q, actions)
                        }
                    }
                    LibraryFilter.ALBUMS -> if (results.albums.isEmpty()) {
                        item(key = "no-albums") { LibraryHint("没有找到「$q」相关的专辑。") }
                    } else {
                        items(results.albums, key = { "a:${it.id}" }) { album ->
                            Row(
                                Modifier.fillMaxWidth().clickable { AppSettings.addRecentSearch(q); onOpenAlbum(album.id) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Artwork(album.cover.artworkAt(ROW_ART_PX), Modifier.size(52.dp), MaterialTheme.shapes.small, placeholder = ImageVector.vectorResource(AppIcons.Album))
                                Column(Modifier.weight(1f)) {
                                    Text(album.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        listOfNotNull(album.artist.takeIf { it.isNotBlank() }, songsLabel(album.songCount)).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    LibraryFilter.ARTISTS -> if (results.artists.isEmpty()) {
                        item(key = "no-artists") { LibraryHint("没有找到「$q」相关的艺术家。") }
                    } else {
                        items(results.artists, key = { "ar:${it.id}" }) { artist ->
                            Row(
                                Modifier.fillMaxWidth().clickable { AppSettings.addRecentSearch(q); onOpenArtist(artist.id) }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Artwork(artist.cover.artworkAt(ROW_ART_PX), Modifier.size(52.dp), CircleShape, placeholder = ImageVector.vectorResource(AppIcons.Person))
                                Column(Modifier.weight(1f)) {
                                    Text(artist.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${artist.albumCount} 张专辑",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One song of the results, played with the others found beside it. */
@Composable
private fun SongRow(song: Song, songs: List<Song>, index: Int, query: String, actions: SongActions) {
    SongListItem(
        song = song,
        onClick = {
            AppSettings.addRecentSearch(query)
            actions.playAll(songs, index, false, "搜索")
        },
        isCurrent = song.videoId == actions.currentVideoId,
        isPlaying = actions.isPlaying,
        onPlayNext = { actions.playNext(song) },
        onAddToQueue = { actions.addToQueue(song) },
    )
}
