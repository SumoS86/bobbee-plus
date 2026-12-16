package app.bobbee.music.data

import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore

/** One audio file from the device library. Listens, ratings and playlists are keyed by [path]. */
data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val albumArtist: String,
    val durationMs: Long,
    val trackNumber: Int,
    val discNumber: Int,
    val year: Int,
    val genre: String,
    val path: String,
    val folder: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val bitrateKbps: Int,
    val dateAdded: Long,
    val dateModified: Long,
    /** Each artist on its own ("Bach, Clara Schumann" → Bach, Clara Schumann), per the separators in Settings. */
    val artists: List<String> = listOf(artist),
    /** Each genre on its own. */
    val genres: List<String> = if (genre.isBlank()) emptyList() else listOf(genre),
    /** Read from the file's own header once its tags have been read; 0 until then, or if the format doesn't say. */
    val sampleRate: Int = 0,
    val bitDepth: Int = 0,
) {
    /** A file another app opened with Bobbee, which isn't in the library: [path] is its URI (see Incoming). */
    val isExternal: Boolean get() = path.startsWith("content://") || path.startsWith("file://")

    val uri: Uri get() = if (isExternal) Uri.parse(path) else ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)

    /** Short format label such as "FLAC" or "MP3 · 320". */
    val formatLabel: String
        get() {
            // Songs from the YouTube page have no file; say where they come from instead.
            if (path.startsWith("yt:")) return "YouTube"
            val ext = fileName.substringAfterLast('.', "").uppercase()
            val fmt = when {
                ext.isNotEmpty() -> ext
                else -> mimeType.substringAfter('/').uppercase()
            }
            return if (bitrateKbps > 0) "$fmt · $bitrateKbps kbps" else fmt
        }

    val isLossless: Boolean
        get() = fileName.substringAfterLast('.', "").lowercase() in setOf("flac", "wav", "alac", "aiff", "aif", "ape", "wv")

    /** Lossless and finer than CD: more than 16-bit or more than 48 kHz. */
    val isHiRes: Boolean
        get() = isLossless && (bitDepth > 16 || sampleRate > 48_000)
}

data class Album(
    val id: Long,
    val title: String,
    val artist: String,
    val year: Int,
    val tracks: List<Track>,
) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
    val cover: Track get() = tracks.first()
}

data class Artist(
    val name: String,
    val tracks: List<Track>,
    val albums: List<Album>,
)

data class Genre(val name: String, val tracks: List<Track>)

data class Library(
    val tracks: List<Track> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    /** Folder path → tracks directly inside it. Every file is listed here, duplicates included. */
    val folders: Map<String, List<Track>> = emptyMap(),
    /** Path of a duplicate copy → the copy shown in the library, so history and queues on either agree. */
    val aliases: Map<String, Track> = emptyMap(),
    val genres: List<Genre> = emptyList(),
) {
    val byPath: Map<String, Track> by lazy { aliases + tracks.associateBy { it.path } }

    /** By album id, including the ids of copies of an album in other folders that were merged into it. */
    val albumById: Map<Long, Album> by lazy {
        HashMap<Long, Album>().also { m -> albums.forEach { a -> a.tracks.forEach { t -> m.putIfAbsent(t.albumId, a) }; m[a.id] = a } }
    }

    val artistByName: Map<String, Artist> by lazy { artists.associateBy { it.name } }
    private val artistByKey: Map<String, Artist> by lazy { artists.associateBy { it.name.lowercase() } }

    /** The artist called [name], or for a combined tag like "Bach, Clara Schumann", the first artist in it. */
    fun findArtist(name: String): Artist? =
        artistByName[name] ?: artistByKey[name.lowercase()]
            ?: tracks.firstOrNull { it.artist == name }?.artists?.firstOrNull()?.let { artistByKey[it.lowercase()] }

    val genreByName: Map<String, Genre> by lazy { genres.associateBy { it.name } }

    /** Ranked search over this library, built the first time it's needed. */
    val search: SearchIndex by lazy { SearchIndex(tracks) }

    /** Common root of all folders (for example "/storage/emulated/0"), used as the start of folder browsing. */
    val folderRoot: String by lazy {
        val keys = folders.keys
        if (keys.isEmpty()) return@lazy "/"
        var prefix = keys.first().split('/')
        for (k in keys) {
            val parts = k.split('/')
            var i = 0
            while (i < prefix.size && i < parts.size && prefix[i] == parts[i]) i++
            prefix = prefix.take(i)
        }
        // Keep the storage volume level so the first screen lists real music folders.
        prefix.joinToString("/").ifEmpty { "/" }
    }

    /** Immediate sub-folders of [dir] that contain music somewhere below them. */
    fun subfolders(dir: String): List<String> {
        val base = dir.trimEnd('/') + "/"
        return folders.keys.asSequence()
            .filter { it.startsWith(base) && it != dir }
            .map { base + it.removePrefix(base).substringBefore('/') }
            .distinct()
            .sortedBy { it.substringAfterLast('/').lowercase() }
            .toList()
    }

    /** Number of tracks in [dir] including all of its sub-folders. */
    fun countUnder(dir: String): Int {
        val base = dir.trimEnd('/') + "/"
        return folders.entries.sumOf { (k, v) -> if (k == dir || k.startsWith(base)) v.size else 0 }
    }

    val isEmpty: Boolean get() = tracks.isEmpty()
}

fun formatDuration(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatLongDuration(ms: Long): String {
    val minutes = ms / 60_000
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "$h h $m m" else "$m min"
}

/** "1 track", "2 tracks": a count of songs as the screens show it. */
fun tracksCount(n: Int): String = if (n == 1) "1 track" else "$n tracks"
