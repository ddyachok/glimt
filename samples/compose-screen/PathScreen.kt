package dev.distill.ui.learn

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.distill.shared.path.GraphReply
import dev.distill.shared.path.PathNode
import dev.distill.shared.path.PathReply
import dev.distill.shared.path.PathUiState
import dev.distill.shared.tutor.LessonPurpose
import dev.distill.ui.DistillTheme
import dev.distill.ui.foundation.compose
import dev.distill.ui.icons.DistillIcons
import dev.distill.ui.nav.OnTabReselect
import dev.distill.ui.nu.NuCutLine
import dev.distill.ui.nu.NuEmptyState
import dev.distill.ui.nu.NuHairlineRow
import dev.distill.ui.nu.NuMappingBanner
import dev.distill.ui.nu.NuNodeState
import dev.distill.ui.nu.NuPathNode
import dev.distill.ui.nu.NuPathStage
import dev.distill.ui.nu.NuPillButton
import dev.distill.ui.nu.NuPillSize
import dev.distill.ui.nu.NuPillVariant
import dev.distill.ui.nu.NuToast
import dev.distill.ui.nu.NuType
import dev.distill.ui.shell.dockScrollClearance
import kotlinx.coroutines.launch

/**
 * What the path's taps do. The screen never routes: the host decides where
 * a topic opens and which banner action reaches the Mac.
 *
 * @param start      A topic's action ([topicCta]): the tutor for that topic,
 *                   opened for [purpose]; [skipCheck] starts it past its
 *                   prerequisite check.
 * @param open       Any other node: the topic sheet, or the tutor for a topic Learn has not loaded.
 * @param build      Build, Retry and Rebuild on the banner.
 * @param review     Review on a proposed rebuild (applied on the Mac).
 */
class PathActions(
    val start: (topicId: String, title: String, purpose: LessonPurpose, skipCheck: Boolean) -> Unit = { _, _, _, _ -> },
    val open: (topicId: String, title: String) -> Unit = { _, _ -> },
    val swapIn: (topicId: String) -> Unit = {},
    val setScope: (mode: String, jobId: String?) -> Unit = { _, _ -> },
    val build: () -> Unit = {},
    val review: () -> Unit = {},
    val addVacancy: () -> Unit = {},
    val retry: () -> Unit = {},
    /**
     * Opens a topic's map as a screen of its own, on the native navigation
     * stack (the iPhone: native back, swipe back, the topic as the bar's
     * title). Null re-centres the map in place, with a breadcrumb back.
     */
    val mapTopic: ((topicId: String, title: String) -> Unit)? = null,
)

/** Runs [cta] for [node]; [skip] is the check's "start anyway". */
fun PathActions.startTopic(node: PathNode, cta: TopicCta = node.topicCta(), skip: Boolean = false) =
    if (skip) start(node.topicId, node.title, LessonPurpose.Learn, true)
    else start(node.topicId, node.title, cta.purpose(), false)

internal const val PATH_LIST_TAG = "path-list"
internal const val BACK_PILL_TAG = "path-back-pill"
internal const val CURRENT_NODE_TAG = "path-current-node"
const val CURRENT_KEY = "current"

/**
 * Learn's Path (Figma 41:22611, 41:22850, 41:23600, 41:23762, 41:23975,
 * 43:27085): the two-tone headline, the build banner, the stages with their
 * rail of nodes, and the interview cut line with what falls after it. The
 * eyebrow and the segment switch sit above it in [LearnTabScreen].
 */
@Composable
internal fun PathScreen(state: PathUiState, ui: PathScreenUi?, actions: PathActions, modifier: Modifier = Modifier) {
    val reply = state.reply
    when {
        reply == null || ui == null -> when {
            state.error != null -> NuEmptyState(
                title = "Can't load your path",
                body = "Check your connection, then try again.",
                modifier = modifier,
                action = "Try again" to actions.retry,
            )
            // While the path loads the screen stays still, so nothing jumps when it lands.
            else -> Box(modifier.fillMaxSize())
        }
        ui.emptyCta != null -> Column(modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Spacer(Modifier.height(16.dp))
            NuEmptyState(
                title = ui.headline.first,
                body = ui.headline.second,
                icon = DistillIcons.Career,
                action = ui.emptyCta to actions.addVacancy,
            )
        }
        else -> PathList(reply, state.graph, ui, actions, state.busy, modifier)
    }
}


/** One row of the path list, in screen order. The iPhone and the Mac draw the same rows. */
sealed interface PathItem {
    val key: String

    data object Headline : PathItem { override val key = "headline" }
    data object Banner : PathItem { override val key = "banner" }
    data object UntilThen : PathItem { override val key = "until-then" }
    data class Stage(val stage: PathStageUi) : PathItem { override val key = "stage:${stage.number}" }

    /** [index] counts nodes over every stage, as the cut line does; only one node is ever [current]. */
    data class Node(val node: PathNodeUi, val stage: Int, val index: Int, val lineTop: Boolean, val lineBottom: Boolean) : PathItem {
        val current: Boolean get() = node.state == NuNodeState.Current
        override val key = if (current) CURRENT_KEY else "node:$index"
    }

    /**
     * A run of done topics folded into one row; [first] is the run's first
     * node index, its unfold key. [due] counts the re-check topics right
     * after the run (or right before it, when no run precedes them).
     */
    data class Folded(val stage: Int, val first: Int, val nodes: List<PathNodeUi>, val due: Int, val lineTop: Boolean, val lineBottom: Boolean) : PathItem {
        override val key = "fold:$first"

        /** "3 done", "2 done · 1 due for re-check". */
        val title: String get() = "${nodes.size} done" + if (due > 0) " · $due due for re-check" else ""
    }
    data object Cut : PathItem { override val key = "cut" }

    /** "N more after the interview", the folded row under the cut line (Figma 41:22850). */
    data object Later : PathItem { override val key = "later" }
    data class After(val topicId: String, val title: String, val last: Boolean) : PathItem { override val key = "after:$topicId" }
}

/**
 * The list top to bottom.
 *
 * - Two or more done topics in a row fold into one row where they stood
 *   (Figma "2 solid · 1 due for re-check", now "2 done"), unless their first
 *   index is in [unfolded]. A done topic whose re-check is recommended or
 *   under way stays out of the fold, so its button shows. A run never
 *   crosses the cut line, so nothing moves.
 * - The cut line follows node [CutLineUi.afterIndex] (counted over every
 *   stage's nodes), then the "more after" row and, when [afterOpen], the
 *   topics past it.
 * - The rail runs within a stage and ends at its first and last row, and on
 *   either side of a cut line that splits the stage.
 * - Only the first Current node is lit; any other reads as never probed.
 * - "due for re-check" sits on the one run next to the re-check topics.
 */
fun pathItems(
    ui: PathScreenUi,
    notBuilt: Boolean,
    unfolded: Set<Int>,
    after: List<Pair<String, String>>,
    afterOpen: Boolean,
): List<PathItem> {
    val out = mutableListOf<PathItem>(PathItem.Headline)
    if (ui.banner != null) out += PathItem.Banner
    if (notBuilt) {
        out += PathItem.UntilThen
        return out
    }
    val cut = ui.cutLine
    fun cutHere() {
        out += PathItem.Cut
        if (cut?.below == null) return
        out += PathItem.Later
        if (afterOpen) after.forEachIndexed { i, (id, title) -> out += PathItem.After(id, title, i == after.lastIndex) }
    }
    if (cut != null && cut.afterIndex < 0) cutHere()
    var index = 0
    var lit = false
    ui.stages.forEach { stage ->
        out += PathItem.Stage(stage)
        val numbered = stage.nodes.map { node ->
            val shown = if (node.state == NuNodeState.Current && lit) node.copy(state = NuNodeState.Unprobed) else node
            if (shown.state == NuNodeState.Current) lit = true
            shown to index++
        }
        // Segments of the stage either side of the cut line.
        val cutAt = cut?.afterIndex
        val segments = if (cutAt != null && numbered.any { it.second == cutAt } && numbered.last().second != cutAt) {
            listOf(numbered.filter { it.second <= cutAt }, numbered.filter { it.second > cutAt })
        } else {
            listOf(numbered)
        }
        segments.forEach { segment ->
            // Rows: a run of 2+ solid topics, or one node.
            val rows = mutableListOf<List<Pair<PathNodeUi, Int>>>()
            var run = mutableListOf<Pair<PathNodeUi, Int>>()
            fun flush() {
                if (run.size >= 2 && run.first().second !in unfolded) rows += run.toList() else run.forEach { rows += listOf(it) }
                run = mutableListOf()
            }
            segment.forEach { pair ->
                if (pair.first.state == NuNodeState.Solid && !pair.first.standsOut) run += pair else { flush(); rows += listOf(pair) }
            }
            flush()
            val due = dueByRow(rows.map { row -> if (row.size > 1) null else row[0].first.state })
            rows.forEachIndexed { i, nodes ->
                val top = i > 0
                val bottom = i < rows.lastIndex
                out += if (nodes.size > 1) {
                    PathItem.Folded(stage.number, nodes.first().second, nodes.map { it.first }, due[i], top, bottom)
                } else {
                    PathItem.Node(nodes[0].first, stage.number, nodes[0].second, top, bottom)
                }
            }
            if (cutAt != null && segment.any { it.second == cutAt }) cutHere()
        }
    }
    return out
}

/**
 * Per row ([rows]: null for a folded run, else the single node's state), how
 * many re-check topics the row reports. Each block of consecutive Review rows
 * is counted on the folded run just before it, else on the one just after it.
 */
private fun dueByRow(rows: List<NuNodeState?>): IntArray {
    val due = IntArray(rows.size)
    var i = 0
    while (i < rows.size) {
        if (rows[i] != NuNodeState.Review) { i++; continue }
        var end = i
        while (end + 1 < rows.size && rows[end + 1] == NuNodeState.Review) end++
        val count = end - i + 1
        when {
            i > 0 && rows[i - 1] == null -> due[i - 1] += count
            end + 1 < rows.size && rows[end + 1] == null -> due[end + 1] += count
        }
        i = end + 1
    }
    return due
}

/** The topics past the cut line, id and title: the graph's topics not done that no stage shows. */
fun afterTopics(reply: PathReply, graph: GraphReply?, ui: PathScreenUi): List<Pair<String, String>> {
    if (ui.cutLine == null || reply.after.count == 0 || graph == null) return emptyList()
    val shown = ui.stages.flatMapTo(HashSet()) { s -> s.nodes.map { it.topicId } }
    return graph.nodes.filter { it.id !in shown && !it.isDone }.map { it.id to it.title }
}

@Composable
private fun PathList(reply: PathReply, graph: GraphReply?, ui: PathScreenUi, actions: PathActions, busy: Boolean, modifier: Modifier) {
    val c = DistillTheme.tokens.colors
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    OnTabReselect { list.animateScrollToItem(0) }
    var unfolded by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    var afterOpen by rememberSaveable { mutableStateOf(false) }
    val notBuilt = reply.build.status == "none"
    val after = remember(reply, graph, ui) { afterTopics(reply, graph, ui) }
    val items = remember(ui, notBuilt, unfolded, after, afterOpen) { pathItems(ui, notBuilt, unfolded.toSet(), after, afterOpen) }
    val currentIndex = items.indexOfFirst { it.key == CURRENT_KEY }
    val currentStage = (items.getOrNull(currentIndex) as? PathItem.Node)?.stage
    val byId = remember(reply) { reply.stages.flatMap { it.nodes }.associateBy { it.topicId } }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(PATH_LIST_TAG),
            state = list,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = dockScrollClearance() + 72.dp),
        ) {
            items(items, key = { it.key }) { item ->
                when (item) {
                    PathItem.Headline -> {
                        val style = NuType.headline()
                        Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                            BasicText(ui.headline.first, style = style.copy(color = c.ink.compose()))
                            BasicText(ui.headline.second, style = style.copy(color = c.inkFaint.compose()))
                        }
                    }
                    PathItem.Banner -> ui.banner?.let { banner ->
                        // Build, Retry and Rebuild wait while a write is in flight; Review only toasts.
                        val onAction = when (banner.action) {
                            null -> null
                            "Review" -> actions.review
                            else -> if (busy) null else actions.build
                        }
                        NuMappingBanner(
                            kind = banner.kind,
                            title = banner.title,
                            meta = banner.meta,
                            modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
                            action = if (banner.action != null && onAction != null) banner.action to onAction else null,
                            progress = banner.progress,
                        )
                    }
                    // Figma 41:23600: nothing is ordered yet, so no stages — only what keeps working meanwhile.
                    PathItem.UntilThen -> Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        BasicText("UNTIL THEN", style = NuType.labelCaps().copy(color = c.inkFaint.compose()))
                        BasicText(
                            "Today's set and Next Up keep working — they rank by musts, gaps and deadlines. The path adds the order.",
                            style = NuType.reason().copy(color = c.inkSoft.compose()),
                        )
                    }
                    is PathItem.Stage -> NuPathStage(item.stage.number, item.stage.title, item.stage.figure, item.stage.state, Modifier.padding(top = 8.dp))
                    is PathItem.Node -> {
                        val node = item.node
                        val current = item.current
                        // No outer padding: the rail must run on into the lit card's own line.
                        NuPathNode(
                            title = node.title,
                            state = node.state,
                            modifier = if (current) Modifier.testTag(CURRENT_NODE_TAG) else Modifier,
                            meta = node.meta,
                            trailing = node.trailing,
                            reason = node.reason,
                            isNew = node.isNew,
                            lineTop = item.lineTop,
                            lineBottom = item.lineBottom,
                            action = if (current) byId[node.topicId]?.let { path -> path.topicCta().label() to { actions.startTopic(path) } } else null,
                            onClick = { actions.open(node.topicId, node.title) },
                            eyebrow = "You are here  ·  Stage ${item.stage}",
                            // A done topic's re-check: optional, so quiet; "Recommended" only when needed.
                            secondary = node.recheck?.let { r -> byId[node.topicId]?.let { path -> r.label to { actions.startTopic(path) } } },
                            secondaryNote = node.recheck?.note,
                            tier = node.tier,
                            focusRank = node.focusRank,
                        )
                    }
                    is PathItem.Folded -> {
                        NuPathNode(
                            title = item.title,
                            state = NuNodeState.Collapsed,
                            meta = item.nodes.joinToString(" · ") { it.title },
                            lineTop = item.lineTop,
                            lineBottom = item.lineBottom,
                            onClick = { unfolded = unfolded + item.first },
                        )
                    }
                    PathItem.Cut -> ui.cutLine?.let { cut ->
                        NuCutLine(label = cut.label, figure = cut.figure, modifier = Modifier.padding(top = 8.dp))
                    }
                    // Figma 41:22850: "5 more after the interview", one sample, "tap one to swap it in".
                    PathItem.Later -> ui.cutLine?.below?.let { line ->
                        NuPathNode(
                            title = line,
                            state = NuNodeState.Locked,
                            meta = listOfNotNull(
                                reply.after.sample.firstOrNull()?.ifBlank { null },
                                if (after.isEmpty()) null else "tap one to swap it in",
                            ).joinToString(" · ").ifBlank { null },
                            lineTop = false,
                            lineBottom = false,
                            onClick = if (after.isEmpty()) null else ({ afterOpen = !afterOpen }),
                        )
                    }
                    is PathItem.After -> NuHairlineRow(
                        title = item.title,
                        showDivider = !item.last,
                        trailingContent = {
                            NuPillButton("Swap in", { actions.swapIn(item.topicId) }, variant = NuPillVariant.Secondary, size = NuPillSize.M, enabled = !busy)
                        },
                    )
                }
            }
        }

        // Figma 41:22850: once the lit card has scrolled up out of view, one tap brings it back.
        val offScreen by remember(list, currentIndex) {
            derivedStateOf { currentIndex >= 0 && list.firstVisibleItemIndex > currentIndex }
        }
        if (currentStage != null && offScreen) {
            // The toast's frosted pill, so it stays legible over the rail it floats on.
            // At the top, where the card went: at the bottom it stacked on the
            // accessory and the tab bar and hid the rows under it (audit 10-12 P-4).
            NuToast(
                "Back to stage $currentStage · you are here",
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .testTag(BACK_PILL_TAG)
                    .background(c.bgPage.compose(), RoundedCornerShape(DistillTheme.tokens.radii.pill.dp))
                    .clickable(role = Role.Button) { scope.launch { list.animateScrollToItem(currentIndex) } },
                icon = DistillIcons.ArrowUp,
            )
        }
    }
}

