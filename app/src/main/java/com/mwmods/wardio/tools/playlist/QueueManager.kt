package com.mwmods.wardio.tools.playlist

import com.mwmods.wardio.tools.Song

object QueueManager {

    fun moveToFront(playlist: List<Song>, currentSong: Song, targetSong: Song, frontCount: Int = 0): List<Song> {
        val currentIdx = playlist.indexOfFirst { it.id == currentSong.id }
        if (currentIdx == -1) return playlist

        val targetIdx = playlist.indexOfFirst { it.id == targetSong.id }
        val mutable = playlist.toMutableList()

        if (targetIdx != -1) {
            mutable.removeAt(targetIdx)
        }

        val newCurrentIdx = mutable.indexOfFirst { it.id == currentSong.id }
        if (newCurrentIdx == -1) return playlist

        val insertAt = (newCurrentIdx + 1 + frontCount).coerceIn(0, mutable.size)
        mutable.add(insertAt, targetSong)
        return mutable
    }

    fun moveToEnd(playlist: List<Song>, currentSong: Song, targetSong: Song): List<Song> {
        val currentIdx = playlist.indexOfFirst { it.id == currentSong.id }
        val targetIdx = playlist.indexOfFirst { it.id == targetSong.id }
        if (targetIdx == -1 || currentIdx == -1 || targetIdx == currentIdx) return playlist

        val mutable = playlist.toMutableList()
        mutable.removeAt(targetIdx)
        mutable.add(targetSong)
        return mutable
    }

    /**
     * Puts [targetId] back where it sat before it was queued with "Play next".
     *
     * [order] is the current order (song ids), [homeOrder] the same list as it was before anything
     * was queued. The song goes right after the closest song that comes before it in [homeOrder]
     * and still sits in its own place: a song that is absent, waiting in the queue ([waitingIds])
     * or moved by "Play next" earlier ([displacedIds]) is skipped, because it is no longer where
     * [homeOrder] says it is. When that place is right behind the playing song, the song goes
     * behind the songs still waiting there, so the queue keeps playing first.
     *
     * [targetId] must already be out of [waitingIds] / [displacedIds]. A song that is not in
     * [homeOrder] has no place to go back to: [order] is returned untouched.
     */
    fun returnToHome(
        order: List<Long>,
        currentId: Long?,
        targetId: Long,
        homeOrder: List<Long>,
        displacedIds: Set<Long>,
        waitingIds: Set<Long>
    ): List<Long> {
        val homePos = homeOrder.indexOf(targetId)
        if (homePos == -1) return order

        val rest = order.filter { it != targetId }.toMutableList()
        val posById = HashMap<Long, Int>(rest.size * 2)
        rest.forEachIndexed { i, id -> posById[id] = i }

        var anchor = -1
        var h = homePos - 1
        while (h >= 0) {
            val id = homeOrder[h]
            val at = posById[id]
            if (at != null && id !in displacedIds && id !in waitingIds) {
                anchor = at
                break
            }
            h--
        }

        var insertAt = anchor + 1
        val currentAt = if (currentId != null) posById[currentId] else null
        if (currentAt != null && insertAt == currentAt + 1) {
            while (insertAt < rest.size && rest[insertAt] in waitingIds) insertAt++
        }

        rest.add(insertAt.coerceIn(0, rest.size), targetId)
        return rest
    }
}
