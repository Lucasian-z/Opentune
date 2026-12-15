package com.opentune.data.covers

import com.opentune.data.model.PLAYER_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.data.subsonic.Subsonic

/**
 * One high-resolution image per playing track, even if metadata arrives again
 * later. The one exception is [better]: a sharper catalogue cover found for
 * this very track while it plays, which replaces the first image once.
 *
 * A song from the listener's own server only ever shows a cover this phone
 * holds (see [LocalCovers]): the picture in a downloaded file, or the one the
 * server sent and the phone kept. It's never a catalogue cover, and until one
 * of those is here the player shows its placeholder rather than fetching one
 * from anywhere else.
 */
class PlaybackArtwork(
    // A catalogue cover found before isn't started with: it comes as [better] once it has
    // loaded, as a link that no longer worked left the player with no cover at all.
    private val preferred: (Song) -> String? = { song -> LocalCovers.current(song, PLAYER_ART_PX) },
) {
    private var id: String? = null
    private var url: String? = null
    private var upgraded = false
    fun choose(song: Song, better: String? = null): String? {
        val server = Subsonic.isSubsonic(song.videoId)
        val here = preferred(song)?.takeIf { it.isNotBlank() }
        if (id != song.videoId || url == null) {
            id = song.videoId
            upgraded = false
            url = here ?: if (server) null else song.thumbnailUrl.artworkAt(PLAYER_ART_PX)
        } else if (here != null && here != url && url!!.startsWith("file:") && here.startsWith("file:")) {
            // A sharper copy of this phone's own picture, kept after the song started — the
            // player's size beside the one a list row asked for. The song keeps its picture;
            // only the copy drawn changes.
            url = here
        }
        // A downloaded song's own saved cover stays: it's what was kept with the file.
        if (better != null && !upgraded && url?.startsWith("file:") != true) {
            // A server song's cover is read from this phone alone, never fetched for it.
            if (!server || better.startsWith("file:")) {
                upgraded = true
                url = better.artworkAt(PLAYER_ART_PX)
            }
        }
        return url
    }
    fun clear() { id = null; url = null; upgraded = false }
}
