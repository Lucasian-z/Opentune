package com.opentune.playback

/** The player's four ways through the queue, as its mode button cycles them. */
enum class PlayMode {
    /** One song after another, in the queue's order, and it stops at the end. */
    SEQUENTIAL,

    /** The songs still to come in a shuffled order. */
    SHUFFLE,

    /** The current song again and again. */
    REPEAT_ONE,

    /** A shuffled queue of the songs played most and liked, for wandering the favourites. */
    ROAM,
}
