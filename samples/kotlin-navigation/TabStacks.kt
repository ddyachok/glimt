package dev.distill.ui.nav

/**
 * One screen or sheet on a back stack. [id] is unique for the life of the
 * navigator and never reused, so it keys the entry's saved UI state: two
 * Focus screens for the same node are still two entries with two states.
 */
data class NavEntry<out R>(val id: Long, val route: R)

/**
 * The result of a navigation step: the new [state], and the entries it
 * dropped, whose saved UI state the host should forget.
 */
data class NavChange<T, R>(val state: TabStacks<T, R>, val removed: List<Long> = emptyList())

/**
 * Per-tab back stacks, like a `UITabBarController` of navigation
 * controllers. Every tab owns a stack whose first entry is the tab's root
 * and is never popped; switching tabs keeps each stack as it was. Pushes
 * always land on the selected tab, whichever tab the route belongs to.
 *
 * Immutable: every operation returns a [NavChange]. No Compose here, so the
 * rules are unit-tested on their own.
 *
 * @property reselects How many times each tab was re-tapped while already
 *                     at its root; screens scroll to the top on a change.
 */
data class TabStacks<T, R>(
    val selected: T,
    val stacks: Map<T, List<NavEntry<R>>>,
    val nextId: Long,
    val reselects: Map<T, Int> = emptyMap(),
) {
    init {
        require(selected in stacks) { "No stack for the selected tab $selected" }
        require(stacks.values.all { it.isNotEmpty() }) { "Every tab needs its root entry" }
    }

    /** The selected tab's stack, root first. */
    val entries: List<NavEntry<R>> get() = stacks.getValue(selected)

    /** What the user sees on top of the selected tab. */
    val top: NavEntry<R> get() = entries.last()

    /** Whether the selected tab has anything above its root. */
    val canPop: Boolean get() = entries.size > 1

    /** Opens [route] over the selected tab's top. */
    fun push(route: R): NavChange<T, R> =
        NavChange(withEntries(entries + NavEntry(nextId, route)).copy(nextId = nextId + 1))

    /** Drops the selected tab's top entry; a no-op at the root. */
    fun pop(): NavChange<T, R> =
        if (!canPop) NavChange(this)
        else NavChange(withEntries(entries.dropLast(1)), listOf(top.id))

    /**
     * Pops only when [id] is still the top. A screen's back or dismiss is
     * bound to its own entry, so a late or repeated call (a double tap, a
     * sheet still animating out) never pops the screen underneath.
     */
    fun popEntry(id: Long): NavChange<T, R> =
        if (canPop && top.id == id) pop() else NavChange(this)

    /** Swaps the top for [route] (a sheet that hands over to a screen); the root is never replaced. */
    fun replaceTop(route: R): NavChange<T, R> {
        if (!canPop) return push(route)
        val replaced = top.id
        return NavChange(
            withEntries(entries.dropLast(1) + NavEntry(nextId, route)).copy(nextId = nextId + 1),
            listOf(replaced),
        )
    }

    /**
     * Drops everything above [id] on [tab], whichever tab is selected: the
     * platform's own back (a native back button or swipe) already showed
     * [id], and the stack follows. A no-op when [id] is not on [tab] or is
     * already its top. Sheets above [id] go with the screens.
     */
    fun popTo(tab: T, id: Long): NavChange<T, R> {
        val stack = stacks[tab] ?: return NavChange(this)
        val index = stack.indexOfFirst { it.id == id }
        if (index < 0 || index == stack.lastIndex) return NavChange(this)
        return NavChange(copy(stacks = stacks + (tab to stack.take(index + 1))), stack.drop(index + 1).map { it.id })
    }

    /**
     * Shows [route] on [tab] from anywhere — a toast's "Review", say, which
     * can be tapped on a sheet: the sheets on top of the selected tab and of
     * [tab] close first (a screen pushed over a presented sheet would sit
     * behind it, and a sheet left on a tab switched away from would stay up),
     * then [route] is pushed unless [tab] already shows it on top, so it is
     * never stacked twice.
     */
    fun reveal(tab: T, route: R, isSheet: (R) -> Boolean): NavChange<T, R> {
        require(tab in stacks) { "Unknown tab $tab" }
        val removed = mutableListOf<Long>()
        var next = stacks
        for (t in listOf(selected, tab).distinct()) {
            val stack = next.getValue(t)
            val kept = stack.dropLastWhile { isSheet(it.route) }.ifEmpty { stack.take(1) }
            removed += stack.drop(kept.size).map { it.id }
            next = next + (t to kept)
        }
        val shown = copy(selected = tab, stacks = next)
        if (shown.top.route == route) return NavChange(shown, removed)
        return NavChange(shown.push(route).state, removed)
    }

    /** Drops everything above the selected tab's root. */
    fun popToRoot(): NavChange<T, R> =
        NavChange(withEntries(entries.take(1)), entries.drop(1).map { it.id })

    /** Shows [tab] with its stack as it was left. */
    fun select(tab: T): NavChange<T, R> {
        require(tab in stacks) { "Unknown tab $tab" }
        return NavChange(copy(selected = tab))
    }

    /**
     * A tap on a dock tab: another tab is selected; the selected tab pops to
     * its root; a tab already at its root counts a reselect (scroll to top).
     */
    fun tap(tab: T): NavChange<T, R> = when {
        tab != selected -> select(tab)
        canPop -> popToRoot()
        else -> NavChange(copy(reselects = reselects + (tab to (reselects[tab] ?: 0) + 1)))
    }

    private fun withEntries(list: List<NavEntry<R>>): TabStacks<T, R> = copy(stacks = stacks + (selected to list))

    companion object {
        /** One stack per tab holding just its [root] route, [selected] on show. Roots take ids 0 until tabs.size. */
        fun <T, R> of(tabs: List<T>, selected: T, root: (T) -> R): TabStacks<T, R> {
            require(tabs.isNotEmpty()) { "At least one tab" }
            return TabStacks(
                selected = selected,
                stacks = tabs.mapIndexed { i, tab -> tab to listOf(NavEntry(i.toLong(), root(tab))) }.toMap(),
                nextId = tabs.size.toLong(),
            )
        }
    }
}
