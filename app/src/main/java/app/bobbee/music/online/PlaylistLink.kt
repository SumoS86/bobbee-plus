package app.bobbee.music.online

/**
 * Reading a YouTube playlist link someone pasted: youtube.com (www, m), music.youtube.com and youtu.be, with or
 * without https://. Only the playlist's id (the `list` part) is used, so a link to a song played inside a playlist
 * works too. Nothing here goes online.
 */
object PlaylistLink {
    private val hosts = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be", "www.youtu.be")
    private val idPattern = Regex("[A-Za-z0-9_-]{2,64}")

    /** The playlist id in [link], or null when it isn't a YouTube link with a playlist in it. */
    fun id(link: String): String? {
        val text = link.trim().substringBefore(' ').ifEmpty { return null }
        val uri = runCatching { java.net.URI(if ("://" in text) text else "https://$text") }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
        if (uri.host?.lowercase() !in hosts) return null
        val list = uri.rawQuery.orEmpty().split('&')
            .map { it.substringBefore('=') to it.substringAfter('=', "") }
            .firstOrNull { it.first == "list" }?.second
            ?.let { java.net.URLDecoder.decode(it, "UTF-8") }
        return list?.takeIf { idPattern.matches(it) }
    }

    /**
     * Mixes (ids starting "RD") are made for each listener as they play, so there's no fixed list to copy; YouTube
     * Music's radios are mixes too.
     */
    fun isMix(id: String): Boolean = id.startsWith("RD")

    /**
     * Lists that belong to whoever is signed in (Watch later, Liked videos, YouTube Music's likes): always private, and
     * YouTube answers for them in a way the extractor can't read, so they're named before asking.
     */
    fun isPersonal(id: String): Boolean = id in setOf("WL", "LL", "LM")

    /** The address the extractor reads [id] from. */
    fun url(id: String) = "https://www.youtube.com/playlist?list=$id"
}
