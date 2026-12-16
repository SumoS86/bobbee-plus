package app.bobbee.music.online

import java.util.concurrent.ConcurrentHashMap

/**
 * The songs from the YouTube page that Bobbee knows about right now (search results, and what's been queued), by
 * path. They aren't in the library, so this is where the queue, the player and the artwork find their details.
 */
object OnlineCatalog {
    private val items = ConcurrentHashMap<String, OnlineItem>()

    fun add(item: OnlineItem) {
        items[Online.pathFor(item.videoId)] = item
    }

    fun addAll(list: List<OnlineItem>) = list.forEach(::add)

    operator fun get(path: String): OnlineItem? = items[path]
}
