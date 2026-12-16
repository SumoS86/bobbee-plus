package app.bobbee.music.download

import app.bobbee.music.online.OnlineProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * "Download from a link": a song, album or playlist link, typed in or shared to Bobbee+, looked up before anything is
 * downloaded. Kept outside the screen (like the playlist import) so turning the phone doesn't lose it.
 */
object LinkLookup {
    sealed interface State {
        data object Closed : State
        data class Open(val text: String = "", val problem: String? = null) : State
        data class Looking(val text: String, val read: Int) : State
        /** Found: [title] and [detail] describe it, [songs] are what would download; [kind] is what it is. */
        data class Found(val text: String, val title: String, val detail: String, val songs: List<Song>, val kind: SetKind) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Closed)
    val state: StateFlow<State> = _state

    /** Opens the dialog with [text]; a link in it is looked up straight away when [lookNow] (the YouTube page is on). */
    fun open(text: String, lookNow: Boolean = true) {
        _state.value = State.Open(text)
        if (lookNow && Meta.findUrl(text) != null) look()
    }

    fun edit(text: String) = _state.update { s -> if (s is State.Open) State.Open(text) else s }

    fun look() {
        val text = when (val s = _state.value) {
            is State.Open -> s.text
            is State.Found -> s.text
            else -> return
        }
        if (text.isBlank()) return
        _state.value = State.Looking(text, 0)
        job = scope.launch {
            _state.value = try {
                when (val link = Sources.link(text)) {
                    null -> State.Open(text, "That isn't a link to a YouTube song, album or playlist")
                    is DownloadLink.One -> {
                        val s = Sources.song(link.url)
                        State.Found(text, s.title, s.artist, listOf(s), SetKind.Song)
                    }
                    is DownloadLink.Many -> {
                        val id = runCatching { org.schabi.newpipe.extractor.ServiceList.YouTube.playlistLHFactory.getId(link.url) }.getOrNull().orEmpty()
                        if (app.bobbee.music.online.PlaylistLink.isMix(id)) State.Open(text, OnlineProblem.Mix.message)
                        else {
                            val list = Sources.songs(link.url) { n -> _state.update { s -> if (s is State.Looking) s.copy(read = n) else s } }
                            val count = list.songs.size
                            val songs = "$count ${if (count == 1) "song" else "songs"}" + if (list.cut) " (the first $count)" else ""
                            State.Found(text, list.name, (if (list.isAlbum) "Album · " else "Playlist · ") + songs, list.songs, if (list.isAlbum) SetKind.Album else SetKind.Playlist)
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                State.Open(text, OnlineProblem.ofImport(e).message)
            }
        }
    }

    /** Back from looking (or from what was found) to the link. */
    fun back() {
        job?.cancel()
        val s = _state.value
        _state.value = State.Open(
            when (s) {
                is State.Looking -> s.text
                is State.Found -> s.text
                is State.Open -> s.text
                State.Closed -> ""
            },
        )
    }

    fun close() {
        job?.cancel()
        _state.value = State.Closed
    }
}
