package app.bobbee.music.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepingTest {
    private var id = 0L
    private fun t(path: String) = Track(
        id = ++id, title = path.substringAfterLast('/'), artist = "a", album = "b", albumId = id, albumArtist = "a", durationMs = 100_000,
        trackNumber = 0, discNumber = 1, year = 0, genre = "", path = path, folder = path.substringBeforeLast('/'),
        fileName = path.substringAfterLast('/'), mimeType = "", sizeBytes = 1, bitrateKbps = 0, dateAdded = 0, dateModified = 0,
    )
    private fun lib(vararg paths: String): Library {
        val tracks = paths.map(::t)
        return Library(tracks, folders = tracks.groupBy { it.folder })
    }

    @Test fun `backup round trip keeps everything`() {
        val d = KeptData(
            listens = listOf(ListenEntity(path = "/m/a.mp3", timestamp = 5)),
            meta = listOf(TrackMetaEntity("/m/a.mp3", liked = true, rating = 4, lyricsOffsetMs = 250)),
            playlists = listOf(PlaylistEntity(name = "Road", created = 9) to listOf("/m/a.mp3", "/m/b.mp3")),
            vibes = listOf(VibeEntity("/m/a.mp3", "happy", 3)),
            savedQueues = listOf(SavedQueueEntity(name = "Q", created = 1, paths = "/m/a.mp3\n/m/b.mp3", index = 1)),
            ownLyrics = listOf(LyricsCacheEntity("/m/a.mp3", "plain", "la la", "Your lyrics", 7, pinned = true)),
            settings = JSONObject().put("theme_mode", JSONObject().put("t", "s").put("v", "Dark")),
            smartPlaylists = listOf(SmartPlaylistEntity(name = "Fresh", created = 4, rules = SmartStarters.all.first().toJson())),
            onlineTracks = listOf(
                OnlineTrackEntity("yt:saved", "Saved song", "Artist", "", 200_000, "https://i.ytimg.com/vi/saved/hq.jpg", savedAt = 11),
                OnlineTrackEntity("yt:heard", "Heard song", "Other", "", 150_000, null, savedAt = null),
            ),
            onlinePlays = listOf(OnlinePlayEntity(path = "yt:heard", timestamp = 12)),
            onlinePlaylists = listOf(OnlinePlaylistEntity(name = "Mix tape", created = 13, source = "https://www.youtube.com/playlist?list=PLx") to listOf("yt:heard", "yt:saved")),
        )
        val back = BackupJson.read(JSONObject(BackupJson.write(d, 100).toString()))
        val smart = back.smartPlaylists.single()
        assertEquals("Fresh" to 4L, smart.name to smart.created)
        assertEquals(SmartStarters.all.first().rules, SmartPlaylist.fromJson(0, smart.name, smart.rules).rules)
        assertEquals(d.listens.map { it.path to it.timestamp }, back.listens.map { it.path to it.timestamp })
        assertEquals(d.meta, back.meta)
        assertEquals(d.playlists.map { it.first.name to it.second }, back.playlists.map { it.first.name to it.second })
        assertEquals(d.vibes, back.vibes)
        assertEquals("/m/a.mp3\n/m/b.mp3", back.savedQueues.single().paths)
        assertEquals("la la", back.ownLyrics.single().text)
        assertEquals("Dark", back.settings!!.getJSONObject("theme_mode").getString("v"))
        // The YouTube page's songs, history and playlists.
        assertEquals(d.onlineTracks, back.onlineTracks)
        assertEquals(d.onlinePlays.map { it.path to it.timestamp }, back.onlinePlays.map { it.path to it.timestamp })
        val list = back.onlinePlaylists.single()
        assertEquals(Triple("Mix tape", 13L, "https://www.youtube.com/playlist?list=PLx"), Triple(list.first.name, list.first.created, list.first.source))
        assertEquals(listOf("yt:heard", "yt:saved"), list.second)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `other files are refused`() { BackupJson.read(JSONObject("""{"app":"Other"}""")) }

    @Test fun `a file that isn't a backup says so with the new name`() {
        val e = runCatching { BackupJson.read(JSONObject("""{"listens":[]}""")) }.exceptionOrNull()
        assertEquals("Not a Bobbee backup", (e as IllegalArgumentException).message)
    }

    @Test fun `new backups carry the name Bobbee`() {
        val empty = KeptData(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), null)
        assertEquals("Bobbee", BackupJson.write(empty, 1).getString("app"))
    }

    @Test fun `a Bobbee backup restores in Bobbee+`() {
        val old = JSONObject("""{"app":"Bobbee","format":1,"exportedAt":1,"listens":[["/m/a.mp3",5]],"playlists":[{"name":"Road","created":9,"paths":["/m/a.mp3"]}]}""")
        val d = BackupJson.read(old)
        assertEquals(listOf("/m/a.mp3" to 5L), d.listens.map { it.path to it.timestamp })
        assertEquals("Road" to listOf("/m/a.mp3"), d.playlists.single().let { it.first.name to it.second })
    }

    @Test fun `moved files are found by name, nearest folders first, ties left alone`() {
        val library = lib("/new/Music/Band/Album/01 Song.mp3", "/new/Music/Other/02 Song.mp3", "/new/Music/X/03 Dup.mp3", "/new/Music/Y/03 Dup.mp3")
        val moves = Relink.find(listOf("/old/Band/Album/01 Song.mp3", "/old/Z/03 Dup.mp3", "/old/gone.mp3", "/new/Music/Other/02 Song.mp3"), library)
        assertEquals(mapOf("/old/Band/Album/01 Song.mp3" to "/new/Music/Band/Album/01 Song.mp3"), moves)
        assertEquals("/new/a/b/x.mp3", Relink.pick("/old/a/b/x.mp3", listOf("/new/a/b/x.mp3", "/new/c/b/x.mp3")))
        assertNull(Relink.pick("/old/q/x.mp3", listOf("/new/a/x.mp3", "/new/b/x.mp3")))
    }

    @Test fun `M3U entries resolve by path or by name`() {
        val library = lib("/m/Music/Band/One.mp3", "/m/Music/Band/Two Words.mp3")
        val text = "\uFEFF#EXTM3U\n#EXTINF:100,Band - One\n/m/Music/Band/One.mp3\n\nfile:///sd/Band/Two%20Words.mp3\nC:\\Music\\Missing.mp3\n"
        val entries = M3u.entries(text)
        assertEquals(listOf("/m/Music/Band/One.mp3", "/sd/Band/Two Words.mp3", "C:/Music/Missing.mp3"), entries)
        assertEquals(listOf("One.mp3", "Two Words.mp3"), M3u.resolve(entries, library).map { it.fileName })
    }

    @Test fun `M3U output lists paths with their info lines`() {
        val out = M3u.write(lib("/m/x.mp3").tracks)
        assertTrue(out.startsWith("#EXTM3U\n#EXTINF:100,a - x.mp3\n/m/x.mp3"))
    }
}
