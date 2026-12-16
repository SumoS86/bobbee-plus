package app.bobbee.music.download

import app.bobbee.music.data.Library
import app.bobbee.music.data.PlaylistItemEntity
import app.bobbee.music.data.PlaylistWithCount
import app.bobbee.music.data.Track
import app.bobbee.music.data.playlistPage
import app.bobbee.music.data.withLiveCounts
import app.bobbee.music.online.Online
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A playlist's count is what its page lists, with the songs Bobbee+ downloads into playlists ("Add to a playlist") as
 * well as the user's own: never more after songs are deleted (a playlist that kept saying 114), and never fewer
 * than the page shows.
 */
class PlaylistCountsTest {
    private fun track(path: String) = Track(
        id = path.hashCode().toLong(), title = path.substringAfterLast('/'), artist = "A", album = "R", albumId = 1, albumArtist = "A",
        durationMs = 1, trackNumber = 0, discNumber = 1, year = 0, genre = "", path = path, folder = path.substringBeforeLast('/'),
        fileName = path.substringAfterLast('/'), mimeType = "", sizeBytes = 1, bitrateKbps = 0, dateAdded = 0, dateModified = 0,
    )

    private var nextId = 1L
    private fun item(playlist: Long, path: String) = PlaylistItemEntity(id = nextId++, playlistId = playlist, path = path, position = nextId.toInt())

    /** A download as Saver names it: Music/<Album artist>/<Album>/<Artist> - <Title>.<ext>. */
    private fun downloaded(n: Int) = "/storage/emulated/0/Music/Artist $n/Album $n/Artist $n - Song $n.m4a"
    private fun own(n: Int) = "/storage/emulated/0/Music/Mine/Track $n.flac"

    /** What the Playlists tab, Add to playlist, Android Auto and the download dialog show for [id]. */
    private fun count(id: Long, items: List<PlaylistItemEntity>, lib: Library, stale: Int = 0) =
        withLiveCounts(listOf(PlaylistWithCount(id, "p$id", 0, count = stale)), items, lib).single().count

    /** What the playlist's page lists. */
    private fun page(id: Long, items: List<PlaylistItemEntity>, lib: Library) = playlistPage(items.filter { it.playlistId == id }, lib)

    /**
     * A playlist of 114 songs, downloads and the user's own files mixed, about half of them deleted from the phone
     * since. Its rows stay (so a song comes back if its file does), and the count follows the page.
     */
    @Test fun gymCountsWhatsLeftAfterDeletions() {
        val paths = (1..114).map { if (it % 2 == 0) downloaded(it) else own(it) }
        val gym = paths.map { item(7, it) }
        val all = Library(tracks = paths.map(::track))
        assertEquals(114, page(7, gym, all).size)
        assertEquals(114, count(7, gym, all, stale = 114))

        // Every third song deleted, downloads and own files alike, then the rest of the first half.
        val gone = paths.filterIndexed { i, _ -> i % 3 == 0 || i < 40 }.toSet()
        val left = Library(tracks = paths.filterNot { it in gone }.map(::track))
        val shown = page(7, gym, left).size
        assertEquals(114 - gone.size, shown)
        assertEquals(shown, count(7, gym, left, stale = 114))
    }

    /**
     * A download added to the playlist as it finished shows once the library has scanned its file; until then it's in
     * neither the page nor the count, and then in both.
     */
    @Test fun aNewDownloadCountsOnceThePageListsIt() {
        val items = listOf(item(1, own(1)), item(1, downloaded(2)))
        val beforeScan = Library(tracks = listOf(track(own(1))))
        assertEquals(1, page(1, items, beforeScan).size)
        assertEquals(1, count(1, items, beforeScan, stale = 2))
        val afterScan = Library(tracks = listOf(track(own(1)), track(downloaded(2))))
        assertEquals(2, page(1, items, afterScan).size)
        assertEquals(2, count(1, items, afterScan, stale = 2))
    }

    /**
     * Bobbee+'s copy of a song in a playlist's own folder (Music/<Playlist>/01 - Artist - Title) is a duplicate the
     * library shows as the other copy; the page lists its row, so it's counted.
     */
    @Test fun aPlaylistFolderCopyTheLibraryShowsAsAnotherCopyIsCounted() {
        val album = track(downloaded(3))
        val copy = "/storage/emulated/0/Music/gym/01 - Artist 3 - Song 3.m4a"
        val items = listOf(item(1, copy), item(1, own(4)))
        val lib = Library(tracks = listOf(album, track(own(4))), aliases = mapOf(copy to album))
        assertEquals(listOf(album.path, own(4)), page(1, items, lib).map { it.second.path })
        assertEquals(2, count(1, items, lib))
    }

    /**
     * Your playlists list songs from your music; a YouTube song isn't one of them (the YouTube page keeps its own
     * playlists). A row for one is listed nowhere, so it isn't counted; once downloaded, the file's row is.
     */
    @Test fun aYouTubeRowCountsOnlyIfThePageListsIt() {
        val items = listOf(item(1, Online.pathFor("dQw4w9WgXcQ")), item(1, downloaded(5)))
        val lib = Library(tracks = listOf(track(downloaded(5))))
        assertEquals(page(1, items, lib).size, count(1, items, lib, stale = 2))
        assertEquals(1, count(1, items, lib, stale = 2))
    }

    /** Whatever is deleted, from whichever playlist, every playlist's count is exactly its page's length. */
    @Test fun everyCountMatchesItsPage() {
        val rnd = java.util.Random(42)
        val paths = (1..60).map { if (rnd.nextBoolean()) downloaded(it) else own(it) } + Online.pathFor("x")
        val items = (1..400).map { item((1 + rnd.nextInt(5)).toLong(), paths[rnd.nextInt(paths.size)]) }
        val lists = (1L..6L).map { PlaylistWithCount(it, "p$it", 0, count = 999) }
        repeat(30) {
            val kept = paths.filter { !Online.isOnline(it) && rnd.nextInt(4) != 0 }
            val copies = paths.filter { !Online.isOnline(it) && it !in kept && rnd.nextInt(3) == 0 }.associateWith { track(kept.random(kotlin.random.Random(rnd.nextLong()))) }
            val lib = Library(tracks = kept.map(::track), aliases = copies)
            val counts = withLiveCounts(lists, items, lib).associate { it.id to it.count }
            for (p in lists) assertEquals("playlist ${p.id}", page(p.id, items, lib).size, counts.getValue(p.id))
        }
    }
}
