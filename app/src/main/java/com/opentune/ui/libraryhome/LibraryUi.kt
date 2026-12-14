package com.opentune.ui.libraryhome

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.model.CARD_ART_PX
import com.opentune.data.model.ROW_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.browse.SongActions
import com.opentune.ui.components.Artwork
import com.opentune.ui.components.SongListItem
import com.opentune.ui.theme.AppIcons
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text

/** "797 首歌曲", the way the library pages count things. */
internal fun songsLabel(count: Int): String = "$count 首歌曲"

/** "更新于 2025年11月20日" for a moment kept; null when it isn't known. */
internal fun updatedLabel(millis: Long?): String? {
    if (millis == null || millis <= 0L) return null
    val format = java.text.SimpleDateFormat("yyyy年M月d日", java.util.Locale.CHINA)
    return "更新于 " + format.format(java.util.Date(millis))
}

/** The big name at the top of a library page, with its line under it. */
@Composable
internal fun LibraryTitle(title: String, subtitle: String?) {
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** One of the four ways into the library: a glyph in a tinted circle, and its name. */
@Composable
internal fun LibraryEntryTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier
            .height(84.dp)
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The favourites card: its first cover, how many songs are in it, and Play. */
@Composable
internal fun FavouritesCard(favourites: List<Song>, onClick: () -> Unit, onPlay: () -> Unit) {
    val cover = favourites.firstOrNull()?.thumbnailUrl
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(
            cover.artworkAt(ROW_ART_PX),
            Modifier.size(56.dp),
            MaterialTheme.shapes.medium,
            placeholder = ImageVector.vectorResource(AppIcons.Favorite),
        )
        Column(Modifier.weight(1f)) {
            Text("我的收藏", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                if (favourites.isEmpty()) "还没有收藏的歌曲" else songsLabel(favourites.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        FilledIconButton(
            onClick = onPlay,
            enabled = favourites.isNotEmpty(),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
        ) {
            Icon(ImageVector.vectorResource(AppIcons.PlayArrow), "播放收藏")
        }
    }
}

/** A playlist as Home lists it: its cover, its name, how many songs, and a menu to play it. */
@Composable
internal fun LibraryPlaylistRow(
    item: LibraryData.PlaylistItem,
    onClick: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Artwork(
            item.cover.artworkAt(ROW_ART_PX),
            Modifier.size(56.dp),
            MaterialTheme.shapes.small,
            placeholder = ImageVector.vectorResource(AppIcons.QueueMusic),
        )
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                songsLabel(item.songCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(ImageVector.vectorResource(AppIcons.MoreVert), "歌单选项", Modifier.size(22.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("播放") }, onClick = { menu = false; onPlay() })
                DropdownMenuItem(text = { Text("随机播放") }, onClick = { menu = false; onShuffle() })
            }
        }
    }
}

/** An album in a sideways row, the way Discover lists them. */
@Composable
internal fun LibraryAlbumCard(album: Subsonic.Album, onClick: () -> Unit) {
    Column(
        Modifier.width(148.dp).clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(6.dp),
    ) {
        Artwork(
            album.cover.artworkAt(CARD_ART_PX),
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
            modifier = Modifier.padding(top = 8.dp),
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

/** A list of songs as rows, with their menu, as every library page shows them. */
internal fun LazyListScope.librarySongRows(songs: List<Song>, actions: SongActions, source: String) {
    itemsIndexed(songs, key = { i, song -> "$source:$i:${song.videoId}" }) { index, song ->
        SongListItem(
            song = song,
            onClick = { actions.playAll(songs, index, false, source) },
            isCurrent = song.videoId == actions.currentVideoId,
            isPlaying = actions.isPlaying,
            onPlayNext = { actions.playNext(song) },
            onAddToQueue = { actions.addToQueue(song) },
        )
    }
}

/** What a page says while there is nothing to list. */
@Composable
internal fun LibraryHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
    )
}
