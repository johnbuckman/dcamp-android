package com.decentespresso.dcamp.ui.views

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decentespresso.dcamp.api.DcampRoute
import com.decentespresso.dcamp.api.NewForYouEntry
import com.decentespresso.dcamp.api.Person
import com.decentespresso.dcamp.api.PlainText
import com.decentespresso.dcamp.api.ReactionGroup
import com.decentespresso.dcamp.api.Services
import com.decentespresso.dcamp.api.activityReadReactions
import com.decentespresso.dcamp.api.reactionsFeed
import com.decentespresso.dcamp.ui.Dest
import com.decentespresso.dcamp.ui.LocalRouter
import com.decentespresso.dcamp.ui.NewForYouStore
import com.decentespresso.dcamp.ui.Router
import com.decentespresso.dcamp.ui.T
import com.decentespresso.dcamp.ui.theme.Avatar
import com.decentespresso.dcamp.ui.theme.DC
import com.decentespresso.dcamp.ui.theme.DcampTheme
import com.decentespresso.dcamp.ui.theme.RelativeTime
import kotlinx.coroutines.launch

private val MentionColor = Color(0xFF7C3AED)     // the bell's @ colour (.act-badge-mention)
private val DmColor = Color(0xFF0EA5E9)
private val ReactionsColor = Color(0xFFD9463E)   // the bell's heart (.act-badge-boost)
private val NewTopicColor = Color(0xFFEA8A0C)
private val ReplyColor = Color(0xFF1F6FD6)
private val PipRed = Color(0xFFDC2626)

/** Red count pip, as on the Direct Messages card. */
@Composable
private fun UnreadPip(count: Int, fontSize: Int = 12) {
    if (count <= 0) return
    Text(if (count > 999) "999+" else "$count", fontSize = fontSize.sp, fontWeight = FontWeight.Bold, color = Color.White,
        maxLines = 1, softWrap = false,
        modifier = Modifier.background(PipRed, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp))
}

/**
 * Open a row of New: a topic (ThreadDetailView lands on its first unread reply), a mention's
 * route, a DM, or the Reactions page. From the docked panel, a row replaces the screen the
 * panel opened last (if it's still on top), so working down the list doesn't stack screens.
 */
fun openNewEntry(router: Router, store: NewForYouStore, e: NewForYouEntry, fromSidebar: Boolean) {
    store.noteOpened(e)
    val dest: Dest? = when (e) {
        is NewForYouEntry.Topic -> Dest.Thread(e.item.mid)
        is NewForYouEntry.Mention -> router.destFor(e.item.route)
        is NewForYouEntry.Dm -> Dest.Dm(e.convo.id)
        is NewForYouEntry.Reactions -> Dest.Reactions
    }
    if (dest == null) { router.open(e.item()?.route); store.sidebarOpened = null; return }
    val last = store.sidebarOpened
    if (fromSidebar && last != null && router.backStack.lastOrNull() == last) router.pop()
    router.push(dest)
    store.sidebarOpened = if (fromSidebar) dest else null
}

private fun NewForYouEntry.item() = when (this) {
    is NewForYouEntry.Mention -> item
    is NewForYouEntry.Reactions -> item
    else -> null
}

/** The home "New" pill: red count first, opens and closes the list below (like Summarize/Hide). */
@Composable
fun NewPill(count: Int, expanded: Boolean, onClick: () -> Unit) {
    val c = DcampTheme.colors
    Row(
        Modifier.background(if (expanded) c.accent.copy(alpha = 0.12f) else c.panel, CircleShape)
            .border(1.dp, if (expanded) c.accent else c.lineStrong, CircleShape)
            .clickable { onClick() }.padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UnreadPip(count, fontSize = 11)
        Text(T("New"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 1)
        Text(if (expanded) "▴" else "▾", fontSize = 10.sp, color = c.inkSoft)
    }
}

/** One row of New: avatar with a kind badge, title, mention line, preview, meta, red count. */
@Composable
fun NewForYouRow(entry: NewForYouEntry, modifier: Modifier = Modifier) {
    val c = DcampTheme.colors
    val who: Person? = when (entry) {
        is NewForYouEntry.Topic -> entry.mentions.firstOrNull()?.actor ?: entry.item.latestAuthor
        is NewForYouEntry.Mention -> entry.item.actor
        is NewForYouEntry.Dm -> entry.convo.lead
        is NewForYouEntry.Reactions -> entry.item.actor
    }
    val (icon: ImageVector, tint: Color) = when (entry) {
        is NewForYouEntry.Topic -> when {
            entry.mentions.isNotEmpty() -> Icons.Filled.AlternateEmail to MentionColor
            entry.item.isNew -> Icons.Filled.Campaign to NewTopicColor
            else -> Icons.AutoMirrored.Filled.Reply to ReplyColor
        }
        is NewForYouEntry.Mention -> Icons.Filled.AlternateEmail to MentionColor
        is NewForYouEntry.Dm -> Icons.Filled.Email to DmColor
        is NewForYouEntry.Reactions -> Icons.Filled.Favorite to ReactionsColor
    }
    val title = when (entry) {
        is NewForYouEntry.Topic -> PlainText.strip(entry.item.subject ?: "")
        is NewForYouEntry.Mention ->
            if (isChatRoute(entry.item.route)) T("Mentioned you in the Chat Room")
            else T("Mentioned you in") + " " + PlainText.strip(entry.item.subject ?: "")
        is NewForYouEntry.Dm -> entry.convo.title
        is NewForYouEntry.Reactions -> T("Reactions on your posts")
    }
    val mentionLine = (entry as? NewForYouEntry.Topic)?.mentions?.firstOrNull()?.let { m ->
        val name = m.actor?.name.orEmpty()
        if (name.isEmpty()) T("mentioned you") else "@$name ${T("mentioned you")}"
    }
    val preview = when (entry) {
        is NewForYouEntry.Topic -> entry.item.preview?.let { PlainText.strip(it) }
        is NewForYouEntry.Mention -> entry.item.preview?.let { PlainText.strip(it) }
        is NewForYouEntry.Dm -> entry.convo.last?.let { PlainText.strip(it) }
        is NewForYouEntry.Reactions -> (entry.item.preview ?: entry.item.subject)?.let { PlainText.strip(it) }
    }
    val unread = when (entry) {
        is NewForYouEntry.Topic -> entry.item.unreadCount
        is NewForYouEntry.Mention -> 1 + entry.item.moreCount
        is NewForYouEntry.Dm -> entry.convo.unreadCount
        is NewForYouEntry.Reactions -> 1 + entry.item.moreCount
    }
    val meta = when (entry) {
        is NewForYouEntry.Topic -> listOf(RelativeTime.string(entry.item.latestAt), entry.item.latestAuthor?.name, entry.item.forum)
        is NewForYouEntry.Mention -> listOf(RelativeTime.string(entry.item.created), entry.item.actor?.name,
            if (isChatRoute(entry.item.route)) T("Chat Room") else null)
        is NewForYouEntry.Dm -> listOf(RelativeTime.string(entry.convo.lastAt), T("Direct message"))
        is NewForYouEntry.Reactions -> listOf(RelativeTime.string(entry.item.created), entry.item.actor?.name)
    }.filterNotNull().filter { it.isNotEmpty() }.joinToString(" · ")

    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 4.dp, end = 4.dp)) {
            Avatar(person = who, size = 40.dp)
            Box(Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp).size(19.dp)
                .background(tint, CircleShape).border(2.dp, c.panel, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(10.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.ink, maxLines = 2)
            mentionLine?.let { Text(it, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = MentionColor, maxLines = 1) }
            preview?.takeIf { it.isNotEmpty() }?.let { Text(it, fontSize = 13.sp, color = c.inkSoft, maxLines = 2) }
            Text(meta, fontSize = 11.sp, color = c.muted, maxLines = 1)
        }
        UnreadPip(unread)
    }
}

private fun isChatRoute(route: String?): Boolean =
    route != null && route.contains("chat") && DcampRoute.messageID(route) == null && DcampRoute.dmID(route) == null

/** A row that opens on tap and offers "Mark read" on long-press (sent at once). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NewForYouTappableRow(
    entry: NewForYouEntry,
    store: NewForYouStore,
    highlighted: Boolean = false,
    padding: androidx.compose.foundation.layout.PaddingValues,
    onOpen: () -> Unit,
) {
    val c = DcampTheme.colors
    var menu by remember { mutableStateOf(false) }
    Box {
        NewForYouRow(entry, Modifier
            .background(if (highlighted) c.accent.copy(alpha = 0.14f) else Color.Transparent)
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
            .padding(padding))
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(T("Mark read")) }, onClick = { menu = false; store.markNow(entry) })
        }
    }
}

/** Load more / error / empty states shared by the inline list and the docked panel. */
@Composable
private fun NewForYouEmpty(store: NewForYouStore) {
    val c = DcampTheme.colors
    val scope = rememberCoroutineScope()
    val err = store.loadError
    when {
        err != null && !store.loading -> Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${T("Couldn't load New")}: $err", fontSize = 13.sp, color = c.muted, modifier = Modifier.weight(1f))
            Text(T("Try again"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.link,
                modifier = Modifier.clickable { scope.launch { store.load() } })
        }
        store.isCaughtUp && !store.loading ->
            Text(T("You’re all caught up"), fontSize = 13.sp, color = c.muted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp))
        else -> Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(strokeWidth = 2.dp, color = c.accent, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun PartialError(store: NewForYouStore) {
    val c = DcampTheme.colors
    val scope = rememberCoroutineScope()
    store.loadError?.let { err ->
        Text("⚠ ${T("Couldn't load all of New.")} $err ${T("Try again")}", fontSize = 13.sp, color = c.muted,
            modifier = Modifier.fillMaxWidth().clickable { scope.launch { store.load() } }.padding(vertical = 6.dp))
    }
}

@Composable
private fun LoadMoreRow(store: NewForYouStore) {
    val c = DcampTheme.colors
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxWidth().clickable(enabled = !store.loadingMore && !store.loading) { scope.launch { store.loadMore() } }
        .padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
        if (store.loadingMore) CircularProgressIndicator(strokeWidth = 2.dp, color = c.accent, modifier = Modifier.size(16.dp))
        else Text("${T("Load more")} ▾", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
    }
}

/**
 * New expanded under its pill on home, like the summary under Summarize. Rows open the topic,
 * DM, mention or Reactions; coming back home the list re-reads in place and the opened row is
 * gone. Long-press → Mark read (sent at once). On tablets, "Show in sidebar" docks it.
 */
@Composable
fun NewForYouInlinePanel(store: NewForYouStore, onDock: () -> Unit) {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    val scope = rememberCoroutineScope()
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 600
    val rows = store.visibleEntries
    // Runs each time home reappears (back from a row): re-read in place.
    LaunchedEffect(Unit) { if (store.loaded) store.refreshInPlace() else store.load() }

    Column(Modifier.fillMaxWidth().background(c.panel, RoundedCornerShape(DC.radius))
        .border(1.dp, c.line, RoundedCornerShape(DC.radius)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(T("New"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted)
            Spacer(Modifier.weight(1f))
            if (wide) {
                Text("⇤ ${T("Show in sidebar")}", color = c.link, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { onDock() })
            }
            if ((rows.isNotEmpty() || store.canLoadMore) && store.snapshot != null) {
                Text("✓ ${T("Mark all read")}", color = if (store.loading) c.muted else c.link, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(enabled = !store.loading) { scope.launch { store.markAll() } })
            }
        }
        if (rows.isEmpty() && !store.canLoadMore) {
            NewForYouEmpty(store)
        } else {
            Column {
                PartialError(store)
                rows.forEachIndexed { i, e ->
                    androidx.compose.runtime.key(e.id) {
                        if (i > 0) Divider(color = c.line)
                        NewForYouTappableRow(e, store, padding = androidx.compose.foundation.layout.PaddingValues(vertical = 10.dp)) {
                            openNewEntry(router, store, e, fromSidebar = false)
                        }
                    }
                }
                if (store.canLoadMore) { Divider(color = c.line); LoadMoreRow(store) }
            }
        }
    }
}

/**
 * New docked in the tablet side panel (from "Show in sidebar"), like a pinned summary. A tapped
 * row opens on the right and stays in the list, highlighted, until another row is tapped; rows
 * opened one after another replace the right-hand screen instead of stacking.
 */
@Composable
fun NewForYouSidebarView(store: NewForYouStore, onClose: () -> Unit) {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    val scope = rememberCoroutineScope()
    val rows = store.sidebarEntries
    val depth = router.backStack.size
    var lastDepth by remember { mutableStateOf(depth) }

    LaunchedEffect(Unit) { if (store.loaded) store.refreshInPlace() else store.load() }
    // Going back (a screen closed) re-reads the list.
    LaunchedEffect(depth) {
        if (depth < lastDepth) store.refreshInPlace()
        lastDepth = depth
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        scope.launch { store.refreshInPlace() }
        onPauseOrDispose { }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { store.clearKept(); store.sidebarOpened = null } }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(T("New"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.ink)
            UnreadPip(store.count)
            Spacer(Modifier.weight(1f))
            if ((rows.isNotEmpty() || store.canLoadMore) && store.snapshot != null) {
                // "Read" = mark all read (short, so it fits beside the X on one line, like the web)
                Text("✓ ${T("Read")}", color = if (store.loading) c.muted else c.link, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(enabled = !store.loading) { scope.launch { store.markAll() } })
            }
            // a plain round (X) hides the panel
            Box(Modifier.size(28.dp).border(1.dp, c.lineStrong, CircleShape).clip(CircleShape).clickable { onClose() },
                contentAlignment = Alignment.Center) {
                Text("✕", color = c.inkSoft, fontSize = 13.sp)
            }
        }
        Divider(color = c.line)
        DcampPull(onRefresh = { store.load() }) {
            if (rows.isEmpty() && !store.canLoadMore) {
                Column(Modifier.fillMaxSize().padding(14.dp)) { NewForYouEmpty(store) }
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    item { Box(Modifier.padding(horizontal = 12.dp)) { PartialError(store) } }
                    items(rows, key = { it.id }) { e ->
                        NewForYouTappableRow(e, store, highlighted = store.keptEntry?.id == e.id,
                            // room on the right for the scroll bar beside the count
                            padding = androidx.compose.foundation.layout.PaddingValues(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 22.dp)) {
                            store.keep(e)
                            openNewEntry(router, store, e, fromSidebar = true)
                        }
                        Divider(color = c.line)
                    }
                    if (store.canLoadMore) item { LoadMoreRow(store) }
                }
            }
        }
    }
}

/** Reactions on your posts (`reactions_feed`), one group per post, newest first. Opening the
 *  page clears the bell's reaction roundup (`activity_read boosts=1`), as the web does. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionsView() {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    val groups = com.decentespresso.dcamp.ui.rememberRetained("groups") { androidx.compose.runtime.mutableStateListOf<ReactionGroup>() }
    var loading by remember { mutableStateOf(groups.isEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        runCatching { Services.api.reactionsFeed() }
            .onSuccess { groups.clear(); groups.addAll(it.groups); error = null }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = it.message }
        loading = false
        runCatching { Services.api.activityReadReactions() }
    }
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Text(T("Reactions on your posts"), fontSize = 22.sp, fontWeight = FontWeight.Black, color = c.ink,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp))
        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp, color = c.accent, modifier = Modifier.size(22.dp))
            }
            groups.isEmpty() -> Text(error ?: T("No reactions on your posts in the past 30 days."), fontSize = 14.sp,
                color = c.muted, modifier = Modifier.padding(18.dp))
            else -> LazyColumn {
                items(groups, key = { (it.route ?: "") + "|" + (it.id ?: 0) }) { g ->
                    Column(Modifier.fillMaxWidth().clickable { router.open(g.route) }.padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(PlainText.strip(g.subject ?: ""), fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                                color = c.ink, maxLines = 2, modifier = Modifier.weight(1f))
                            if (g.new > 0) UnreadPip(g.new)
                        }
                        g.snippet?.takeIf { it.isNotEmpty() }?.let {
                            Text(PlainText.strip(it), fontSize = 13.sp, color = c.inkSoft, maxLines = 2)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            g.reactors.take(12).forEach { r ->
                                Text("${r.content ?: ""} ${r.person?.name ?: ""}", fontSize = 12.sp,
                                    color = if ((r.new ?: 0) != 0) c.ink else c.inkSoft,
                                    modifier = Modifier.background(c.panel, CircleShape).border(1.dp, c.line, CircleShape)
                                        .padding(horizontal = 8.dp, vertical = 2.dp))
                            }
                            if (g.reactors.size > 12) Text("+${g.reactors.size - 12}", fontSize = 12.sp, color = c.muted)
                        }
                        Text(RelativeTime.string(g.lastAt), fontSize = 11.sp, color = c.muted)
                    }
                    Divider(color = c.line)
                }
            }
        }
    }
}
