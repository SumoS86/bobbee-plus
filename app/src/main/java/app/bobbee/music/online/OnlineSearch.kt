package app.bobbee.music.online

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The YouTube page's search, kept outside the screen so its results are still there after visiting another tab, and a
 * search carries on if the page is left while it runs. A new search replaces one still running.
 */
object OnlineSearch {
    sealed interface State {
        data object Idle : State
        data class Loading(val query: String) : State
        data class Results(val query: String, val items: List<OnlineItem>) : State
        data class Failed(val query: String, val problem: OnlineProblem) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    fun search(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        job?.cancel()
        _state.value = State.Loading(q)
        job = scope.launch {
            _state.value = try {
                val found = YouTube.search(q)
                OnlineCatalog.addAll(found)
                State.Results(q, found)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                State.Failed(q, OnlineProblem.of(e))
            }
        }
    }

    /** Forgets the results (the page was switched off). */
    fun clear() {
        job?.cancel()
        _state.value = State.Idle
    }
}
