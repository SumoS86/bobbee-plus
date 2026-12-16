package app.bobbee.music.online

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Importing a YouTube playlist from a link, kept outside the screen (like [OnlineSearch]) so turning the phone, or
 * the screen being made again, doesn't lose the link or stop the import: the dialog only shows the state kept here.
 * One import at a time.
 */
object OnlineImport {
    sealed interface State {
        data object Closed : State

        /** The dialog is up with [link] typed in; [problem] is why the last try didn't work. */
        data class Open(val link: String = "", val problem: OnlineProblem? = null) : State

        /** Reading the playlist at [link]: [read] songs so far. */
        data class Reading(val link: String, val read: Int) : State

        /** Made: the page opens it and says so, then closes this. */
        data class Done(val result: OnlineLibrary.ImportResult.Done) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Closed)
    val state: StateFlow<State> = _state.asStateFlow()

    fun open() {
        if (_state.value == State.Closed) _state.value = State.Open()
    }

    fun edit(link: String) {
        _state.update { s -> if (s is State.Open) s.copy(link = link, problem = null) else s }
    }

    fun start(library: OnlineLibrary) {
        val open = _state.value as? State.Open ?: return
        if (open.link.isBlank()) return
        val link = open.link
        _state.value = State.Reading(link, 0)
        job = scope.launch {
            val result = library.importPlaylist(link) { n -> _state.update { s -> if (s is State.Reading) s.copy(read = n) else s } }
            // Once it's all read it's saved whole (see importPlaylist), so a Cancel that came too late still shows it.
            _state.value = when (result) {
                is OnlineLibrary.ImportResult.Failed -> if (_state.value is State.Reading) State.Open(link, result.problem) else _state.value
                is OnlineLibrary.ImportResult.Done -> State.Done(result)
            }
        }
    }

    /** Stops reading, back to the link; or, when not reading, closes the dialog. */
    fun cancel() {
        val s = _state.value
        if (s is State.Reading) {
            job?.cancel()
            job = null
            _state.value = State.Open(s.link)
        } else {
            close()
        }
    }

    fun close() {
        job?.cancel()
        job = null
        _state.value = State.Closed
    }
}
