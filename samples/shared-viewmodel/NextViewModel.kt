package dev.distill.shared.next

import dev.distill.shared.data.DataChange
import dev.distill.shared.data.DataChangeEvents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

data class NextUiState(
    val loading: Boolean = true,
    /** Only when there is nothing on screen; a failed refresh behind cards toasts instead. */
    val error: String? = null,
    val reply: NextReply? = null,
    /** Cards moved to later whose server write is still in flight — hidden from any reply. */
    val pendingSnoozes: Set<String> = emptySet(),
    /**
     * Cards whose «Later» landed today (local). Hidden until the day turns,
     * so a row built from another source (the board's tasks) or a stale read
     * cannot bring one back between the snooze and the next server reply.
     */
    val snoozedToday: Set<String> = emptySet(),
) {
    /** Every card key a screen should not show: in flight or put off today. */
    val hiddenKeys: Set<String> get() = pendingSnoozes + snoozedToday

    val nextUp: NextCandidate? get() = reply?.candidates?.firstOrNull()
    val queue: List<NextCandidate> get() = reply?.candidates?.drop(1).orEmpty()
    val todaySet: List<NextCandidate> get() = reply?.todaySet.orEmpty()
    val today: NextToday? get() = reply?.today

    /** Loaded, and nothing to do: the screen's empty state, never a blank card. */
    val isEmpty: Boolean get() = reply != null && reply.candidates.isEmpty()

    val showsLoading: Boolean get() = loading && reply == null && error == null
}

/**
 * The next pick: what to do now, Today's set, and «Later».
 *
 * The ranking is the server's (`GET /api/next`). This view model keeps it
 * current: it re-reads after any write the app makes ([DataChangeEvents.changes],
 * debounced so a rating sweep costs one request; [DataChange.Next] is ignored
 * because [later] already re-reads after its own snooze), and «Later» removes the
 * card at once so the next one is Next Up before the network answers.
 *
 * A landed «Later» is remembered for the rest of the local day ([today], in
 * [timeZone]) and forgotten when the day turns.
 *
 * [scope] must be single-threaded (Main): the in-flight refresh sequencing and
 * the state read-modify-writes assume no two of its coroutines run in parallel.
 */
@OptIn(FlowPreview::class, ExperimentalTime::class)
class NextViewModel(
    private val api: NextBackend,
    private val scope: CoroutineScope,
    private val timeZone: String,
    changes: Flow<DataChange> = DataChangeEvents.changes,
    private val events: Events = Events(),
    private val today: () -> LocalDate = { Clock.System.todayIn(TimeZone.of(timeZone)) },
) {
    class Events(val toast: (message: String, isError: Boolean) -> Unit = { _, _ -> })

    private val _state = MutableStateFlow(NextUiState())
    val state: StateFlow<NextUiState> = _state.asStateFlow()

    private var inFlight: Job? = null

    /** The local day [NextUiState.snoozedToday] belongs to. */
    private var snoozedOn: LocalDate? = null

    init {
        scope.launch { changes.filter { it != DataChange.Next }.debounce(CHANGE_DEBOUNCE_MS).collect { refresh() } }
    }

    /** Call when the screen shows (and on app foreground / window focus). */
    fun onAppear() {
        _state.update { it.copy(loading = true, error = null) }
        refresh()
    }

    fun retry() = onAppear()

    /** «Later»: gone until the user's next local day, here as on the server. */
    fun later(candidate: NextCandidate) {
        val key = candidate.key
        val before = _state.value.reply
        val candidateIndex = before?.candidates?.indexOfFirst { it.key == key } ?: -1
        val todayIndex = before?.todaySet?.indexOfFirst { it.key == key } ?: -1
        _state.update { s -> s.copy(pendingSnoozes = s.pendingSnoozes + key, reply = s.reply?.without(key)) }
        scope.launch {
            val failed = try {
                api.snoozeNext(candidate.kind, candidate.id, timeZone)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                true
            }
            if (!failed) {
                forgetSnoozesIfTheDayTurned()
                snoozedOn = today()
            }
            _state.update { s ->
                s.copy(
                    pendingSnoozes = s.pendingSnoozes - key,
                    snoozedToday = if (failed) s.snoozedToday else s.snoozedToday + key,
                    reply = if (failed) s.reply?.restoring(candidate, candidateIndex, todayIndex) else s.reply,
                )
            }
            if (failed) events.toast("Couldn't move that to later. Check your connection.", true)
            // Success: the server now decides, without the card. Failure: the card is
            // already back; re-read for anything else that changed, but don't toast twice.
            refresh(announceFailure = !failed)
        }
    }

    private fun forgetSnoozesIfTheDayTurned() {
        val on = snoozedOn ?: return
        if (today() == on) return
        snoozedOn = null
        _state.update { it.copy(snoozedToday = emptySet()) }
    }

    private fun refresh(announceFailure: Boolean = true) {
        forgetSnoozesIfTheDayTurned()
        inFlight?.cancel()
        inFlight = scope.launch {
            try {
                val reply = api.fetchNext(timeZone)
                _state.update { s ->
                    s.copy(loading = false, error = null, reply = s.hiddenKeys.fold(reply) { r, key -> r.without(key) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_state.value.reply != null) {
                    _state.update { it.copy(loading = false) }
                    if (announceFailure) events.toast(LOAD_FAILED, true)
                } else {
                    _state.update { it.copy(loading = false, error = LOAD_FAILED) }
                }
            }
        }
    }

    private fun NextReply.restoring(candidate: NextCandidate, candidateIndex: Int, todayIndex: Int) = copy(
        candidates = candidates.insertedAt(candidate, candidateIndex),
        todaySet = todaySet.insertedAt(candidate, todayIndex),
    )

    /** Puts [item] back at [index] (clamped); no-op when it was not in the list or is back already. */
    private fun List<NextCandidate>.insertedAt(item: NextCandidate, index: Int): List<NextCandidate> =
        if (index < 0 || any { it.key == item.key }) this
        else toMutableList().apply { add(index.coerceAtMost(size), item) }

    companion object {
        /** Long enough to fold a rating sweep into one request, short enough to feel live. */
        const val CHANGE_DEBOUNCE_MS = 400L
        private const val LOAD_FAILED = "Couldn't load your next step."
    }
}
