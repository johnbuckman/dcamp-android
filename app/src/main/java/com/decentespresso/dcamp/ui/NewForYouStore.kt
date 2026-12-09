package com.decentespresso.dcamp.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.decentespresso.dcamp.api.ActivityItem
import com.decentespresso.dcamp.api.ApiException
import com.decentespresso.dcamp.api.DMConversation
import com.decentespresso.dcamp.api.DcampApi
import com.decentespresso.dcamp.api.DcampRoute
import com.decentespresso.dcamp.api.NewForYouEntry
import com.decentespresso.dcamp.api.NewForYouItem
import com.decentespresso.dcamp.api.NewForYouPage
import com.decentespresso.dcamp.api.Services
import com.decentespresso.dcamp.api.activityFeed
import com.decentespresso.dcamp.api.activityReadIDs
import com.decentespresso.dcamp.api.activityReadReactions
import com.decentespresso.dcamp.api.dmMarkRead
import com.decentespresso.dcamp.api.newForYou
import com.decentespresso.dcamp.api.newForYouRead
import com.decentespresso.dcamp.api.newForYouReadAll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * State behind the home "New" pill and its list: topics with unread posts (`new_for_you`),
 * unread mentions of you (the bell's `activity_feed`), DM conversations with unread messages
 * (`dm_conversations`) and the bell's reaction roundup, merged newest first. Ported from iOS
 * NewForYouStore.swift. Unlike the iOS New page, a mark here (long-press → Mark read) is sent
 * at once, as on the iOS inline list and docked panel, so nothing is held for undo.
 *
 * All state is Compose snapshot state, read and written on the main thread.
 */
class NewForYouStore(private val api: DcampApi = Services.api) {
    companion object {
        const val PAGE_SIZE = 30
        /** The bell window searched for unread mentions (the server's cap). */
        const val FEED_LIMIT = 200
        /** DM conversations searched for unread messages, most recent first. */
        const val DM_LIMIT = 50
    }

    /** Fire-and-forget work (marks, clearing a mention) that must outlive the screen. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Loaded topic rows in the server's order (newest unread first). */
    var rows by mutableStateOf<List<NewForYouItem>>(emptyList()); private set
    var mentions by mutableStateOf<List<ActivityItem>>(emptyList()); private set
    var dms by mutableStateOf<List<DMConversation>>(emptyList()); private set
    var reactions by mutableStateOf<ActivityItem?>(null); private set
    var cursor by mutableStateOf<String?>(null); private set
    /** The first page's snapshot: Mark all read goes only this far. */
    var snapshot by mutableStateOf<Int?>(null); private set
    var serverTotal by mutableStateOf<Int?>(null); private set
    var loading by mutableStateOf(false); private set
    var loadingMore by mutableStateOf(false); private set
    var loaded by mutableStateOf(false); private set
    /** Why the list couldn't load or refresh (shown with Try again, never as "caught up"). */
    var loadError by mutableStateOf<String?>(null); private set
    /** A mark that failed to reach the server; MainView shows it once and clears it. */
    var actionError by mutableStateOf<String?>(null)
    /** Marks being sent right now (row ids): hidden and counted out until the answer. */
    private var inFlight by mutableStateOf<Set<String>>(emptySet())
    /** Rows opened from the list (row id → the time the row showed): they stay out of the
     *  list on the way back even if the server hasn't caught up, until something newer lands. */
    private var opened by mutableStateOf<Map<String, Int>>(emptyMap())
    /** Topics listed at the last count, so the pill can tell which mentions are in a listed
     *  topic (and so not counted twice) before the list has loaded them. */
    private var countedTopicMids: Set<Int> = emptySet()
    /** Bumped by each first-page load and Mark all read; an older answer is dropped. */
    private var generation = 0

    // MARK: - What shows

    val canLoadMore: Boolean get() = cursor != null

    /** Every row in order: topics in the server's order, each mention in a loaded topic folded
     *  into it, other mentions, DMs and the roundup merged in by time. While a topic page is
     *  unloaded, extras older than the last loaded topic wait for Load more. */
    val entries: List<NewForYouEntry>
        get() {
            val loadedMids = rows.map { it.mid }.toSet()
            val folded = mutableMapOf<Int, MutableList<ActivityItem>>()
            val loose = mutableListOf<ActivityItem>()
            for (m in mentions) {
                val mid = DcampRoute.messageID(m.route)
                if (mid != null && mid in loadedMids) folded.getOrPut(mid) { mutableListOf() }.add(m) else loose.add(m)
            }
            val floor = if (canLoadMore) (rows.lastOrNull()?.latestAt ?: Int.MAX_VALUE) else Int.MIN_VALUE
            val extras = (loose.map { NewForYouEntry.Mention(it) } + dms.map { NewForYouEntry.Dm(it) } +
                listOfNotNull(reactions).map { NewForYouEntry.Reactions(it) })
                .filter { it.time >= floor }
                .sortedByDescending { it.time }
            val out = mutableListOf<NewForYouEntry>()
            var i = 0
            for (t in rows) {
                while (i < extras.size && extras[i].time > t.latestAt) { out.add(extras[i]); i++ }
                out.add(NewForYouEntry.Topic(t, folded[t.mid] ?: emptyList()))
            }
            out.addAll(extras.drop(i))
            return out
        }

    /** Rows to show: all but in-flight and just-opened ones. */
    val visibleEntries: List<NewForYouEntry> get() = entries.filter { !isHidden(it) }

    /** The docked panel's opened row: it stays where it was, highlighted, until another row
     *  is opened from the panel, even after a refresh no longer lists it. */
    var keptEntry by mutableStateOf<NewForYouEntry?>(null); private set
    private var keptIndex = 0

    /** Rows for the docked panel: the visible ones, with the opened row kept in place. */
    val sidebarEntries: List<NewForYouEntry>
        get() {
            val v = visibleEntries.toMutableList()
            val k = keptEntry
            if (k != null && v.none { it.id == k.id }) v.add(minOf(keptIndex, v.size), k)
            return v
        }

    /** Keep [e] in the docked panel (call before opening it there); the row kept before goes. */
    fun keep(e: NewForYouEntry) {
        keptIndex = visibleEntries.indexOfFirst { it.id == e.id }.coerceAtLeast(0)
        keptEntry = e
    }

    fun clearKept() { keptEntry = null }

    /** The screen the docked panel opened last: the next row opened there replaces it if it's
     *  still on top, so working down the list doesn't stack screens. */
    var sidebarOpened: Dest? = null

    /** The pill's number: topics with unread posts, plus mentions outside them, plus DM
     *  conversations with unread messages, plus one for new reactions, less those marked or
     *  opened here. */
    val count: Int
        get() {
            val listed = countedTopicMids + rows.map { it.mid }
            val topics = maxOf((serverTotal ?: 0) - rows.count { isHidden(NewForYouEntry.Topic(it, emptyList())) }, 0)
            val looseMentions = mentions.count { m ->
                val mid = DcampRoute.messageID(m.route)
                !(mid != null && mid in listed) && !isHidden(NewForYouEntry.Mention(m))
            }
            val reacted = reactions?.let { if (isHidden(NewForYouEntry.Reactions(it))) 0 else 1 } ?: 0
            return topics + looseMentions + dms.count { !isHidden(NewForYouEntry.Dm(it)) } + reacted
        }

    /** Nothing left to show: loaded, no rows, no further page, no error. */
    val isCaughtUp: Boolean get() = loaded && loadError == null && visibleEntries.isEmpty() && !canLoadMore

    private fun isHidden(e: NewForYouEntry): Boolean =
        e.id in inFlight || (opened[e.id]?.let { e.time <= it } ?: false)

    private fun Throwable.text(): String = (this as? ApiException)?.messageText ?: message ?: "Error"

    // MARK: - Loading

    /** Mentions and DMs, fetched together. A part that fails is left as it was; its error is returned. */
    private suspend fun loadExtras(): String? = coroutineScope {
        val feed = async { runCatchingNC { api.activityFeed(FEED_LIMIT) } }
        val convos = async { runCatchingNC { api.dmConversations(0, DM_LIMIT) } }
        var failure: String? = null
        feed.await().fold({ items ->
            mentions = items.filter { it.kind == "mention" && !it.isRead }
            reactions = items.firstOrNull { it.kind == "boostsum" && !it.isRead }
        }, { failure = it.text() })
        convos.await().fold({ c -> dms = c.conversations.filter { it.unreadCount > 0 } },
            { if (failure == null) failure = it.text() })
        failure
    }

    /** The pill's count (home appears, pull to refresh). Topics from a one-row page, or up to
     *  200 rows when there are mentions to match. A failure keeps the last count. */
    suspend fun refreshCount() {
        loadExtras()
        val hiddenRows = rows.filter { isHidden(NewForYouEntry.Topic(it, emptyList())) }
        val limit = minOf(200, maxOf(if (mentions.isEmpty()) 1 else 200, if (hiddenRows.isEmpty()) 1 else rows.size + 20))
        val page = runCatchingNC { api.newForYou(limit) }.getOrNull() ?: return
        serverTotal = page.totalTopics ?: 0
        if (mentions.isNotEmpty()) countedTopicMids = page.items.map { it.mid }.toSet()
        if (hiddenRows.isNotEmpty() && limit > 1) {
            val listed = page.items.map { it.mid }.toSet()
            val gone = hiddenRows.map { it.mid }.toSet() - listed
            rows = rows.filter { it.mid !in gone }
        }
    }

    private fun apply(page: NewForYouPage, extrasFailure: String?) {
        rows = page.items
        cursor = page.nextCursor
        snapshot = page.snapshot
        serverTotal = page.totalTopics ?: page.items.size
        loadError = extrasFailure
    }

    /** First page (expand, pull to refresh, Try again). */
    suspend fun load() {
        generation++
        val gen = generation
        loading = true
        try {
            coroutineScope {
                val extras = async { loadExtras() }
                val page = runCatchingNC { api.newForYou(PAGE_SIZE) }
                val ef = extras.await()
                if (gen != generation) return@coroutineScope
                page.fold({
                    opened = emptyMap()
                    apply(it, ef)
                    loaded = true
                }, { loadError = it.text() })
            }
        } finally {
            if (gen == generation) loading = false
        }
    }

    /** A row is being opened. Opening a topic or DM reads it on the server; a mention is
     *  cleared in the bell here, as the web's bell does on a click. */
    fun noteOpened(e: NewForYouEntry) {
        opened = opened + (e.id to maxOf(opened[e.id] ?: 0, e.time))
        val ids = e.mentionIDs
        if (ids.isEmpty()) return
        mentions = mentions.filter { it.idsCsv !in ids }
        scope.launch { runCatchingNC { api.activityReadIDs(ids) } }   // like the web bell: best effort
    }

    /** Back on home (or the docked panel) from a row: re-read as many rows as are loaded (up
     *  to 200), so the list is current without losing the reader's place. */
    suspend fun refreshInPlace() {
        if (!loaded || loading || loadingMore) return
        val gen = generation
        coroutineScope {
            val extras = async { loadExtras() }
            val page = runCatchingNC { api.newForYou(minOf(maxOf(PAGE_SIZE, rows.size), 200)) }
            val ef = extras.await()
            if (gen != generation) return@coroutineScope
            page.fold({ apply(it, ef) }, { loadError = it.text() })   // keeps the rows, offers Try again
        }
    }

    /** The next page of topics, after the last row loaded. A row already shown is never repeated. */
    suspend fun loadMore() {
        val c = cursor ?: return
        if (loadingMore || loading) return
        val gen = generation
        loadingMore = true
        try {
            val page = runCatchingNC { api.newForYou(PAGE_SIZE, before = c) }
            if (gen != generation) return
            page.fold({ p ->
                val have = rows.map { it.mid }.toSet()
                rows = rows + p.items.filter { it.mid !in have }
                cursor = p.nextCursor
                p.totalTopics?.let { serverTotal = it }
                loadError = null
            }, { loadError = it.text() })
        } finally { loadingMore = false }
    }

    // MARK: - Marking read

    /** Hide a row and send its mark now: a topic up to the `latest_at` its row showed (plus
     *  any mentions folded into it), a mention in the bell, a DM by a one-message read, the
     *  roundup with `boosts=1`. A failure shows the row again and sets [actionError]. */
    fun markNow(e: NewForYouEntry) {
        if (keptEntry?.id == e.id) keptEntry = null
        if (e.id in inFlight) return
        inFlight = inFlight + e.id
        scope.launch {
            var failure: String? = null
            try {
                when (e) {
                    is NewForYouEntry.Topic -> {
                        api.newForYouRead(listOf(e.item))
                        rows = rows.filter { it.mid != e.item.mid }
                        serverTotal?.let { serverTotal = maxOf(it - 1, 0) }
                    }
                    is NewForYouEntry.Dm -> { api.dmMarkRead(e.convo.id); dms = dms.filter { it.id != e.convo.id } }
                    is NewForYouEntry.Reactions -> { api.activityReadReactions(); reactions = null }
                    is NewForYouEntry.Mention -> {}
                }
            } catch (x: CancellationException) { throw x } catch (x: Exception) { failure = x.text() }
            val ids = e.mentionIDs
            if (ids.isNotEmpty()) {
                try {
                    api.activityReadIDs(ids)
                    mentions = mentions.filter { it.idsCsv !in ids }
                } catch (x: CancellationException) { throw x } catch (x: Exception) { if (failure == null) failure = x.text() }
            }
            inFlight = inFlight - e.id
            failure?.let { actionError = it }
        }
    }

    /** The list's Mark all read: topics up to the first page's snapshot, every unread mention
     *  found, every DM listed, and the reaction roundup. */
    suspend fun markAll() {
        keptEntry = null
        val through = snapshot ?: return
        generation++                                  // drop any load still answering
        loading = false
        try {
            api.newForYouReadAll(through)
            rows = emptyList(); cursor = null; serverTotal = 0
            val ids = mentions.map { it.idsCsv }.filter { it.isNotEmpty() }
            if (ids.isNotEmpty()) { api.activityReadIDs(ids); mentions = emptyList() }
            for (d in dms) { api.dmMarkRead(d.id); dms = dms.filter { it.id != d.id } }
            if (reactions != null) { api.activityReadReactions(); reactions = null }
        } catch (x: CancellationException) { throw x } catch (x: Exception) {
            actionError = x.text()
        }
    }

    /** The avatar menu's Mark everything as read: a fresh snapshot, then every topic up to it.
     *  (That menu clears the bell and DMs itself with `mark_read`.) Throws on failure. */
    suspend fun markEverything() {
        keptEntry = null
        val page = api.newForYou(1)
        val through = page.snapshot ?: throw ApiException(T("Couldn't mark New as read."), "snapshot")
        api.newForYouReadAll(through)
        generation++
        rows = emptyList(); cursor = null; serverTotal = 0
        if (reactions != null) { api.activityReadReactions(); reactions = null }
    }
}

/** runCatching that never swallows coroutine cancellation. */
private inline fun <T> runCatchingNC(block: () -> T): Result<T> =
    try { Result.success(block()) } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }

val LocalNewForYou = staticCompositionLocalOf { NewForYouStore() }
