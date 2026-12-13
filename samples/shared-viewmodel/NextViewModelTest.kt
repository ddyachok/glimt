package dev.distill.shared.next

import dev.distill.shared.data.DataChange
import dev.distill.shared.data.DataChangeEvents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NextViewModelTest {

    private fun cand(id: String, kind: String = NextKinds.STUDY) = NextCandidate(
        kind = kind, id = id, title = "Topic $id", reason = "Intellias lists it as a must. Not probed yet.",
        estimateMin = 15, cta = NextCta(NextVerbs.TUTOR, "Probe"),
    )

    /** Honours its own snoozes, like the server. */
    private inner class FakeNext : NextBackend {
        var candidates = listOf(cand("a"), cand("b"), cand("k", NextKinds.TASK))
        val snoozed = mutableListOf<Triple<String, String, String>>()
        val zones = mutableListOf<String>()
        var fetches = 0
        var failFetch = false
        var failSnooze = false
        var snoozeGate: CompletableDeferred<Unit>? = null
        /** False plays a server that forgot the snooze (a new local day, or a stale read). */
        var honourSnoozes = true

        override suspend fun fetchNext(timeZone: String): NextReply {
            fetches += 1
            zones += timeZone
            if (failFetch) error("offline")
            val live = candidates.filterNot { c -> honourSnoozes && snoozed.any { it.first == c.kind && it.second == c.id } }
            return NextReply(candidates = live, todaySet = live.filter { it.kind == NextKinds.STUDY }.take(3))
        }

        override suspend fun snoozeNext(kind: String, id: String, timeZone: String) {
            snoozeGate?.await()
            if (failSnooze) error("offline")
            snoozed += Triple(kind, id, timeZone)
        }
    }

    private val toasts = mutableListOf<Pair<String, Boolean>>()

    /**
     * A plain scope on the test scheduler, not `backgroundScope`: advanceUntilIdle() skips
     * background work, and these tests drive the view model's coroutines with it. It is not
     * a child of the TestScope, so the never-ending change collector cannot hang runTest.
     */
    private val scopes = mutableListOf<CoroutineScope>()

    @AfterTest
    fun cancelScopes() { scopes.forEach { it.cancel() } }

    private fun TestScope.newScope() = CoroutineScope(StandardTestDispatcher(testScheduler)).also { scopes += it }

    private var day = LocalDate(2026, 10, 1)

    private fun TestScope.vm(fake: FakeNext, changes: kotlinx.coroutines.flow.Flow<DataChange> = emptyFlow()) =
        NextViewModel(fake, newScope(), "Europe/Kyiv", changes, NextViewModel.Events { m, e -> toasts += m to e }, today = { day })

    @Test
    fun appearingLoadsNextUpTheQueueAndTodaysSet() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        assertTrue(vm.state.value.showsLoading)
        vm.onAppear(); advanceUntilIdle()

        val s = vm.state.value
        assertEquals("a", s.nextUp?.id)
        assertEquals(listOf("b", "k"), s.queue.map { it.id })
        assertEquals(listOf("a", "b"), s.todaySet.map { it.id })
        assertFalse(s.showsLoading)
        assertEquals(listOf("Europe/Kyiv"), fake.zones)
    }

    @Test
    fun laterPromotesTheNextCardAtOnceAndPersists() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()

        vm.later(vm.state.value.nextUp!!)
        assertEquals("b", vm.state.value.nextUp?.id)            // before any network
        assertEquals(listOf("b"), vm.state.value.todaySet.map { it.id })

        advanceUntilIdle()
        assertEquals(listOf(Triple(NextKinds.STUDY, "a", "Europe/Kyiv")), fake.snoozed)
        assertEquals("b", vm.state.value.nextUp?.id)
        assertEquals(2, fake.fetches)                            // re-read after the snooze landed
    }

    @Test
    fun aRefreshLandingMidSnoozeDoesNotBringTheCardBack() = runTest {
        val fake = FakeNext().apply { snoozeGate = CompletableDeferred() }
        val changes = MutableSharedFlow<DataChange>(extraBufferCapacity = 16)
        val vm = vm(fake, changes)
        runCurrent()
        vm.onAppear(); advanceUntilIdle()

        vm.later(vm.state.value.nextUp!!); runCurrent()          // snooze in flight
        changes.tryEmit(DataChange.Topic)
        advanceTimeBy(NextViewModel.CHANGE_DEBOUNCE_MS + 1); runCurrent()
        assertEquals("b", vm.state.value.nextUp?.id)             // server still has "a"; the VM hides it

        fake.snoozeGate!!.complete(Unit); advanceUntilIdle()
        assertEquals("b", vm.state.value.nextUp?.id)
    }

    @Test
    fun aFailedLaterPutsTheCardBackAndSaysSo() = runTest {
        val fake = FakeNext().apply { failSnooze = true }
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()

        vm.later(vm.state.value.nextUp!!); advanceUntilIdle()
        assertEquals("a", vm.state.value.nextUp?.id)
        assertTrue(toasts.single().second)
        assertTrue(vm.state.value.pendingSnoozes.isEmpty())
    }

    @Test
    fun aBurstOfChangesRefreshesOnce() = runTest {
        val fake = FakeNext()
        val changes = MutableSharedFlow<DataChange>(extraBufferCapacity = 16)
        val vm = vm(fake, changes)
        runCurrent()
        vm.onAppear(); advanceUntilIdle()
        assertEquals(1, fake.fetches)

        repeat(5) { changes.tryEmit(DataChange.Topic) }          // a rating sweep
        advanceTimeBy(NextViewModel.CHANGE_DEBOUNCE_MS + 1); advanceUntilIdle()
        assertEquals(2, fake.fetches)

        fake.candidates = listOf(cand("b"))                      // the drill closed "a"
        changes.tryEmit(DataChange.Probe)
        advanceTimeBy(NextViewModel.CHANGE_DEBOUNCE_MS + 1); advanceUntilIdle()
        assertEquals("b", vm.state.value.nextUp?.id)
    }

    @Test
    fun nothingToDoIsAnEmptyStateNotALoadingOne() = runTest {
        val fake = FakeNext().apply { candidates = emptyList() }
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        assertTrue(vm.state.value.isEmpty)
        assertFalse(vm.state.value.showsLoading)
        assertNull(vm.state.value.nextUp)
    }

    @Test
    fun aFailureWithNothingOnScreenShowsTheErrorAndRetryRecovers() = runTest {
        val fake = FakeNext().apply { failFetch = true }
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        assertEquals("Couldn't load your next step.", vm.state.value.error)
        assertFalse(vm.state.value.showsLoading)

        fake.failFetch = false
        vm.retry(); advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertEquals("a", vm.state.value.nextUp?.id)
    }

    @Test
    fun aFailedRefreshKeepsTheCardsOnScreen() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        fake.failFetch = true
        vm.onAppear(); advanceUntilIdle()
        assertEquals("a", vm.state.value.nextUp?.id)
        assertNull(vm.state.value.error)
        assertTrue(toasts.single().second)
    }

    @Test
    fun laterTriggersExactlyOneFetchEvenWhenTheSnoozeAnnouncesANextChange() = runTest {
        // The real api emits DataChange.Next after a snooze; the VM's own later() already refreshes.
        val fake = object : NextBackend {
            var fetches = 0
            val snoozed = mutableSetOf<String>()
            override suspend fun fetchNext(timeZone: String): NextReply {
                fetches += 1
                val live = listOf(cand("a"), cand("b")).filterNot { it.key in snoozed }
                return NextReply(candidates = live, todaySet = live)
            }
            override suspend fun snoozeNext(kind: String, id: String, timeZone: String) {
                snoozed += "$kind:$id"
                DataChangeEvents.emit(DataChange.Next)
            }
        }
        val vm = NextViewModel(fake, newScope(), "Europe/Kyiv", DataChangeEvents.changes, NextViewModel.Events { _, _ -> })
        runCurrent()
        vm.onAppear(); advanceUntilIdle()
        assertEquals(1, fake.fetches)

        vm.later(vm.state.value.nextUp!!)
        advanceTimeBy(NextViewModel.CHANGE_DEBOUNCE_MS * 3); advanceUntilIdle()
        assertEquals(2, fake.fetches)
        assertEquals("b", vm.state.value.nextUp?.id)
    }

    @Test
    fun withoutFiltersBothCandidatesAndTodaysSet() {
        val reply = NextReply(
            candidates = listOf(cand("a"), cand("b")),
            todaySet = listOf(cand("a"), cand("c")),   // "c" is not in candidates
        )
        val out = reply.without("study:a")
        assertEquals(listOf("b"), out.candidates.map { it.id })
        assertEquals(listOf("c"), out.todaySet.map { it.id })
    }

    @Test
    fun aFailedLaterWhileOfflinePutsTheCardBackAtItsPlaceWithOneToast() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        fake.failSnooze = true; fake.failFetch = true

        vm.later(vm.state.value.nextUp!!); advanceUntilIdle()
        assertEquals("a", vm.state.value.nextUp?.id)
        assertEquals(listOf("a", "b"), vm.state.value.todaySet.map { it.id })
        assertEquals(listOf("b", "k"), vm.state.value.queue.map { it.id })
        assertEquals(1, toasts.size)
        assertTrue(vm.state.value.pendingSnoozes.isEmpty())
    }

    @Test
    fun aLandedSnoozeStaysHiddenForTheRestOfTheDay() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()

        vm.later(vm.state.value.nextUp!!); advanceUntilIdle()
        assertEquals(setOf("study:a"), vm.state.value.snoozedToday)
        assertEquals(setOf("study:a"), vm.state.value.hiddenKeys)

        fake.honourSnoozes = false                               // a stale read still lists it
        vm.onAppear(); advanceUntilIdle()
        assertEquals("b", vm.state.value.nextUp?.id)
        assertTrue(vm.state.value.todaySet.none { it.id == "a" })
    }

    @Test
    fun aSnoozeEndsWhenTheLocalDayChanges() = runTest {
        val fake = FakeNext()
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        vm.later(vm.state.value.nextUp!!); advanceUntilIdle()

        day = LocalDate(2026, 10, 2)
        fake.honourSnoozes = false                               // the server's day turned too
        vm.onAppear(); advanceUntilIdle()
        assertTrue(vm.state.value.snoozedToday.isEmpty())
        assertEquals("a", vm.state.value.nextUp?.id)
    }

    @Test
    fun aFailedSnoozeIsNotRememberedForTheDay() = runTest {
        val fake = FakeNext().apply { failSnooze = true }
        val vm = vm(fake)
        vm.onAppear(); advanceUntilIdle()
        vm.later(vm.state.value.nextUp!!); advanceUntilIdle()
        assertTrue(vm.state.value.snoozedToday.isEmpty())
    }
}
