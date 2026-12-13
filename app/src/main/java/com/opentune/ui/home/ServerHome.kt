package com.opentune.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import com.opentune.ui.theme.Icon
import com.opentune.ui.theme.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.opentune.data.subsonic.Subsonic
import com.opentune.ui.components.Artwork
import com.opentune.ui.theme.AppIcons

/**
 * Home's own server block, where Speed dial used to be: the connected Navidrome (or other
 * Subsonic) server by name and address, and All songs opening everything stored on it.
 * Nothing shows while no server is connected.
 */
@Composable
internal fun HomeServerSection(
    onOpenServer: () -> Unit,
    onOpenAllSongs: () -> Unit,
) {
    val server by Subsonic.server.collectAsState()
    val current = server ?: return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenServer).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Artwork(
                null,
                Modifier.size(52.dp),
                MaterialTheme.shapes.small,
                placeholder = ImageVector.vectorResource(AppIcons.Dns),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    current.type?.replaceFirstChar { it.uppercase() } ?: "Your music server",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        current.url.removePrefix("https://").removePrefix("http://"),
                        current.user,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(ImageVector.vectorResource(AppIcons.KeyboardArrowRight), null, Modifier.size(26.dp))
        }
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpenAllSongs).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Artwork(
                null,
                Modifier.size(52.dp),
                MaterialTheme.shapes.small,
                placeholder = ImageVector.vectorResource(AppIcons.QueueMusic),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    com.opentune.ui.theme.tr("All songs"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    com.opentune.ui.theme.tr("Every song on your server"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(ImageVector.vectorResource(AppIcons.KeyboardArrowRight), null, Modifier.size(26.dp))
        }
    }
}
