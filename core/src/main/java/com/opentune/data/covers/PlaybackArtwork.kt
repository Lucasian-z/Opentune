package com.opentune.data.covers

import com.opentune.data.model.PLAYER_ART_PX
import com.opentune.data.model.Song
import com.opentune.data.model.artworkAt
import com.opentune.data.subsonic.Subsonic

/**
 * One image per playing track, even if metadata arrives again later, chosen from the same
 * ordered addresses a list row and the song sheet read ([LocalCovers.covers]): the copy this
 * phone holds (a downloaded file's own picture, the cover its download saved, a cover the
 * server sent), then the listener's own server's cover, then the copy kept at the other size.
 * Whichever of those is there is drawn, so a cover a list shows is never missing here because
 * only a smaller size was kept. The one exception to "one image" is [better]: a sharper
 * catalogue cover found for this very track while it plays, which replaces the first image
 * once — and never for a song from the listener's own server, which shows nothing but its own
 * server's and the phone's own copies.
 */
class PlaybackArtwork(
    /**
     * Every address this phone can draw [song]'s cover from, best first — the same list a list
     * row, the mini bar, the media session and the song sheet use ([LocalCovers.covers]).
     */
    private val candidates: (Song) -> List<String> = { song -> LocalCovers.covers(song, PLAYER_ART_PX) },
) {
    private var id: String? = null
    private var url: String? = null
    private var upgraded = false
    fun choose(song: Song, better: String? = null): String? {
        val server = Subsonic.isSubsonic(song.videoId)
        val here = candidates(song).filter { it.isNotBlank() }
        if (id != song.videoId || url == null) {
            id = song.videoId
            upgraded = false
            // The same addresses a row reads, and the song's own stored cover last — for a song
            // from the listener's own server that's the server's cover address, which the image
            // loader and the media session both resolve; for any other song, its own thumbnail.
            url = here.firstOrNull() ?: song.thumbnailUrl.artworkAt(PLAYER_ART_PX)
        } else {
            // A copy this phone holds that has arrived since the song started takes over the
            // server address the player began with, and a sharper copy of the phone's own
            // picture takes over the smaller one. Both are the same song's cover.
            val local = here.firstOrNull { it.startsWith("file:") }
            if (local != null && local != url) url = local
        }
        // A downloaded song's own saved cover stays: it's what was kept with the file.
        if (better != null && !upgraded && url?.startsWith("file:") != true) {
            // A catalogue cover never replaces a server song's own; only the phone's own copy may.
            if (!server || better.startsWith("file:")) {
                upgraded = true
                url = better.artworkAt(PLAYER_ART_PX)
            }
        }
        return url
    }
    fun clear() { id = null; url = null; upgraded = false }
}
