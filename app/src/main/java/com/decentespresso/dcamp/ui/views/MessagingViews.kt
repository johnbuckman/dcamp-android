package com.decentespresso.dcamp.ui.views

import androidx.compose.foundation.background
import kotlinx.coroutines.launch
import com.decentespresso.dcamp.api.dmRemove
import com.decentespresso.dcamp.api.dmInvite
import com.decentespresso.dcamp.api.dmArchive
import com.decentespresso.dcamp.api.dmDelete
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.decentespresso.dcamp.api.ChatLine
import com.decentespresso.dcamp.api.DMConversation
import com.decentespresso.dcamp.api.DMMessage
import com.decentespresso.dcamp.api.DMThread
import com.decentespresso.dcamp.api.Person
import com.decentespresso.dcamp.api.PlainText
import com.decentespresso.dcamp.api.Services
import com.decentespresso.dcamp.api.markRead
import com.decentespresso.dcamp.api.SessionStore
import com.decentespresso.dcamp.ui.Dest
import com.decentespresso.dcamp.ui.LocalRouter
import com.decentespresso.dcamp.ui.T
import com.decentespresso.dcamp.ui.rememberRetained
import com.decentespresso.dcamp.ui.theme.Avatar
import com.decentespresso.dcamp.ui.theme.AuthorLine
import com.decentespresso.dcamp.ui.theme.DcampTheme
import com.decentespresso.dcamp.ui.theme.dcCard
import com.decentespresso.dcamp.ui.theme.hexColor
import com.decentespresso.dcamp.ui.trix.TranslatableText
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Flat author-headed message row (chat), matching the web: avatar + name/badges + body. */
@Composable
private fun LineRow(author: Person?, html: String, createdAt: Int?, translated: String?) {
    val router = LocalRouter.current
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Avatar(person = author, size = 36.dp, onClick = { author?.id?.let { router.personID = it } })
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            AuthorLine(person = author, date = createdAt)
            TranslatableText(original = html, translated = translated)
        }
    }
}

/** Read-only composer placeholder used until Phase 5 wires the real rich composer. */
@Composable
private fun ComposerPlaceholder(canPost: Boolean, roleNotice: String, placeholder: String) {
    val c = DcampTheme.colors
    if (canPost) {
        Box(Modifier.fillMaxWidth().background(c.bg).padding(14.dp)) {
            Box(Modifier.fillMaxWidth().background(c.panel, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 12.dp)) {
                Text(placeholder, color = c.muted, fontSize = 15.sp)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth().background(c.bg).padding(14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = c.muted, modifier = Modifier.size(18.dp))
            Text(roleNotice, fontSize = 13.sp, color = c.muted)
        }
    }
}

// Chat ----------------------------------------------------------------------

@Composable
fun ChatView(session: SessionStore.State) {
    val c = DcampTheme.colors
    val lines = remember { mutableStateListOf<ChatLine>() }
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        runCatching { Services.api.chatLines() }.getOrNull()?.let { lines.clear(); lines.addAll(it.lines) }
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
        while (isActive) {
            delay(3000)
            val streamingMin = lines.filter { (it.streaming ?: 0) != 0 }.minOfOrNull { it.id }
            val since = streamingMin?.minus(1) ?: (lines.lastOrNull()?.id ?: 0)
            val r = runCatching { Services.api.chatLines(since = since) }.getOrNull() ?: continue
            if (r.lines.isNotEmpty()) {
                val byId = lines.associateBy { it.id }.toMutableMap()
                r.lines.forEach { byId[it.id] = it }
                val merged = byId.values.sortedBy { it.id }
                lines.clear(); lines.addAll(merged)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        LazyColumn(state = listState, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp)) {
            item { Box(Modifier.padding(bottom = 8.dp)) { SummarizeBar(SummaryKind.Chat) } }
            items(lines, key = { it.id }) { line ->
                LineRow(line.author, line.html, line.createdAt, line.bodyTr)
                Divider(color = c.line)
            }
        }
        if (session.canPost) {
            val model = remember { ComposerModel() }
            InlineComposer(T("Message the room… (rich text, @mention)"), model, draftKey = "chat:main") { html ->
                runCatching { Services.api.chatPost(bodyHTML = html) }.isSuccess.also {
                    if (it) runCatching { Services.api.chatLines() }.getOrNull()?.let { r -> lines.clear(); lines.addAll(r.lines) }
                }
            }
        } else {
            ComposerPlaceholder(false,
                T("You have read-only access — chat is for current Decent machine owners."), "")
        }
    }
}

// Direct messages -----------------------------------------------------------

@Composable
fun DMListView(session: SessionStore.State) {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    // Retained so going back from a conversation keeps the loaded pages and scroll position.
    val convos = rememberRetained("convos") { mutableStateListOf<DMConversation>() }
    var loading by remember { mutableStateOf(false) }
    var query by rememberRetained("query") { mutableStateOf("") }
    var offset by rememberRetained("offset") { mutableStateOf(0) }
    var hasMore by rememberRetained("hasMore") { mutableStateOf(true) }
    var loadedFor by rememberRetained("loadedFor") { mutableStateOf<String?>(null) }
    val listState = rememberRetained("list") { androidx.compose.foundation.lazy.LazyListState() }
    var composingNew by remember { mutableStateOf(false) }
    var confirmMarkAll by remember { mutableStateOf(false) }
    val markScope = rememberCoroutineScope()
    if (confirmMarkAll) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmMarkAll = false },
            title = { Text(T("Mark all your direct messages as read?")) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmMarkAll = false
                    convos.forEachIndexed { i, cv -> if (cv.unreadCount > 0) convos[i] = cv.copy(unread = 0) }
                    markScope.launch { Services.api.markRead("dm") }
                }) { Text(T("Mark all read")) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmMarkAll = false }) { Text(T("Cancel")) } },
        )
    }

    suspend fun reload() {
        loading = true
        try {
            val r = runCatching { Services.api.dmConversations(0, 30, query.trim()) }.getOrNull()
            convos.clear(); convos.addAll(r?.conversations ?: emptyList())
            offset = convos.size; hasMore = r?.hasMore ?: false
            loadedFor = query
        } finally { loading = false }
    }
    suspend fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        try {
            val r = runCatching { Services.api.dmConversations(offset, 30, query.trim()) }.getOrNull() ?: return
            // Newest-first: a conversation that got a message since the last page repeats here.
            val have = convos.mapTo(HashSet()) { it.id }
            convos.addAll(r.conversations.filter { it.id !in have }); offset += r.conversations.size; hasMore = r.hasMore
        } finally { loading = false }
    }

    /** Back from a conversation: update the newest page's rows (unread, last message) in place. */
    suspend fun refreshInPlace() {
        val r = runCatching { Services.api.dmConversations(0, 30, query.trim()) }.getOrNull() ?: return
        val fresh = r.conversations.associateBy { it.id }
        convos.forEachIndexed { i, cv -> fresh[cv.id]?.let { if (it != cv) convos[i] = it } }
    }

    LaunchedEffect(query) {
        if (convos.isNotEmpty() && loadedFor == query) { refreshInPlace(); return@LaunchedEffect }
        if (loadedFor != null) delay(300)
        reload()
    }

    LazyColumn(Modifier.fillMaxSize().background(c.bg), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(T("Direct Messages"), fontSize = 22.sp, fontWeight = FontWeight.Black, color = c.ink, modifier = Modifier.weight(1f))
                if (convos.any { it.unreadCount > 0 }) {
                    Text("✓ " + T("Mark all read"), color = c.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { confirmMarkAll = true }.padding(end = 14.dp))
                }
                Text("✎", color = c.accent, fontSize = 22.sp, modifier = Modifier.clickable { composingNew = true })
            }
        }
        item {
            Row(Modifier.fillMaxWidth().background(c.panel, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text(T("Filter by name"), color = c.muted, fontSize = 15.sp)
                    BasicTextField(value = query, onValueChange = { query = it }, singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = c.ink, fontSize = 15.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(c.accent))
                }
            }
            Spacer(Modifier.size(14.dp))
        }
        if (convos.isEmpty() && !loading) {
            item { Box(Modifier.fillMaxWidth().padding(30.dp), contentAlignment = Alignment.Center) {
                Text(if (query.isEmpty()) T("No messages yet") else T("No matches"), color = c.muted) } }
        } else {
            itemsIndexed(convos) { idx, convo ->
                DMConversationRow(convo) {
                    // Opening it reads it: clear the badge now, not only on the refresh after Back.
                    if (convo.unreadCount > 0) convos[idx] = convo.copy(unread = 0)
                    router.push(Dest.Dm(convo.id))
                }
                Divider(color = c.line)
                if (idx == convos.lastIndex && hasMore) LaunchedEffect(convos.size) { loadMore() }
            }
        }
    }

    if (composingNew) {
        NewDMView(onCreated = { convoID -> composingNew = false; router.push(Dest.Dm(convoID)) }, onDismiss = { composingNew = false })
    }
}

@Composable
private fun DMConversationRow(convo: DMConversation, onClick: () -> Unit) {
    val c = DcampTheme.colors
    Row(Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 12.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(person = convo.lead, size = 44.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(convo.title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.ink, maxLines = 1)
            Text(PlainText.strip(convo.last ?: ""), fontSize = 14.sp, color = c.inkSoft, maxLines = 1)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(com.decentespresso.dcamp.ui.theme.RelativeTime.string(convo.lastAt), fontSize = 12.sp, color = c.muted)
            if (convo.unreadCount > 0) {
                Text("${convo.unreadCount}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White,
                    modifier = Modifier.background(c.accent, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
}

@Composable
fun DMThreadView(convoID: Int, session: SessionStore.State) {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    val scope = rememberCoroutineScope()
    var thread by remember(convoID) { mutableStateOf(DMThread()) }
    val listState = rememberLazyListState()
    var partMenu by remember { mutableStateOf(false) }
    var showInvite by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<DMMessage?>(null) }    // message open in the edit sheet
    var deleting by remember { mutableStateOf<DMMessage?>(null) }   // message waiting for delete confirmation
    val context = androidx.compose.ui.platform.LocalContext.current

    // The 6 s poll reloads the whole (newest 40) window, so edits and deletes made
    // elsewhere show up on the next tick: a deleted message is simply missing, an
    // edited one comes back with its new body and edited_at.
    suspend fun reloadThread() { runCatching { Services.api.dmThread(convoID) }.getOrNull()?.let { thread = it } }

    LaunchedEffect(convoID) {
        reloadThread()
        if (thread.messages.isNotEmpty()) listState.scrollToItem(thread.messages.lastIndex)
        while (isActive) { delay(6000); reloadThread() }
    }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(thread.members.joinToString(", ") { it.name }, color = c.inkSoft, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Box {
                Text("⋯", color = c.inkSoft, fontSize = 22.sp, modifier = Modifier.clickable { partMenu = true }.padding(horizontal = 6.dp))
                androidx.compose.material3.DropdownMenu(expanded = partMenu, onDismissRequest = { partMenu = false }) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text(T("Add people")) }, onClick = { partMenu = false; showInvite = true })
                    thread.members.filter { it.id != session.me?.id }.forEach { p ->
                        androidx.compose.material3.DropdownMenuItem(text = { Text("${T("Remove")} ${p.name}") },
                            onClick = { partMenu = false; scope.launch { Services.api.dmRemove(convoID, p.id); reloadThread() } })
                    }
                    androidx.compose.material3.DropdownMenuItem(text = { Text(T("Archive")) },
                        onClick = { partMenu = false; scope.launch { Services.api.dmArchive(convoID); router.pop() } })
                }
            }
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(thread.messages, key = { it.id }) { m ->
                DMBubble(m, showSender = thread.members.size > 2, convoID = convoID, session = session,
                    onEdit = { editing = m }, onDelete = { deleting = m })
            }
        }
        if (session.canPost) {
            val model = remember(convoID) { ComposerModel() }
            InlineComposer(T("Write a direct message… (rich text, @mention)"), model, draftKey = "dm:$convoID") { html ->
                runCatching { Services.api.dmSend(convoID, html) }.isSuccess.also {
                    if (it) runCatching { Services.api.dmThread(convoID) }.getOrNull()?.let { t -> thread = t }
                }
            }
        }
    }

    if (showInvite) {
        PeopleSearchSheet(T("Invite"), onPick = { r -> Services.api.dmInvite(convoID, listOf(r.id), 30); reloadThread() }, onDismiss = { showInvite = false })
    }

    editing?.let { m ->
        ComposeView(ComposeMode.EditDM(m), session,
            onPosted = { editing = null; scope.launch { reloadThread() } }, onDismiss = { editing = null })
    }

    deleting?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(T("Delete this message? It will be removed for everyone in this conversation.")) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        val r = runCatching { Services.api.dmDelete(m.id) }
                        if (r.isSuccess) thread = thread.copy(messages = thread.messages.filter { it.id != m.id })
                        else {
                            val msg = (r.exceptionOrNull() as? com.decentespresso.dcamp.api.ApiException)?.messageText ?: (r.exceptionOrNull()?.message ?: "")
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                        }
                        reloadThread()
                    }
                }) { Text(T("Delete"), color = DcampTheme.colors.danger) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { deleting = null }) { Text(T("Cancel")) } },
        )
    }
}

/** "⋯" beside a DM bubble: Copy link for everyone; Edit / Delete on your own messages
 *  (admins: anyone's). Bot replies and a reply still streaming can't be changed. */
@Composable
private fun DMMenu(message: DMMessage, convoID: Int, session: SessionStore.State, onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = DcampTheme.colors
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var open by remember { mutableStateOf(false) }
    val canModify = session.canPost && (message.isMine || session.isAdmin) &&
        !message.isStreaming && message.sender?.bot != true
    Box {
        Icon(androidx.compose.material.icons.Icons.Filled.MoreHoriz, contentDescription = "More", tint = c.muted,
            modifier = Modifier.size(22.dp).clickable { open = true }.padding(2.dp))
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text(T("Copy link")) }, onClick = {
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(
                    "https://decentespresso.com/dcamp/dm/${session.me?.id ?: 0}/$convoID?m=${message.id}"))
                open = false
            })
            if (canModify) {
                androidx.compose.material3.DropdownMenuItem(text = { Text(T("Edit")) }, onClick = { open = false; onEdit() })
                androidx.compose.material3.DropdownMenuItem(text = { Text(T("Delete"), color = c.danger) }, onClick = { open = false; onDelete() })
            }
        }
    }
}

/** iMessage-style DM bubble (own = blue/right, others = grey/left). */
@Composable
private fun DMBubble(message: DMMessage, showSender: Boolean, convoID: Int, session: SessionStore.State,
                     onEdit: () -> Unit, onDelete: () -> Unit) {
    val c = DcampTheme.colors
    val router = LocalRouter.current
    val mine = message.isMine
    val senderTint = hexColor(message.sender?.avatarColor) ?: c.accent
    val openSender: () -> Unit = { message.sender?.id?.let { router.personID = it } }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom) {
        if (mine) {
            Spacer(Modifier.widthIn(min = 22.dp))
            Box(Modifier.align(Alignment.CenterVertically)) { DMMenu(message, convoID, session, onEdit, onDelete) }
            Spacer(Modifier.size(4.dp))
        }
        else { Avatar(person = message.sender, size = 28.dp, onClick = openSender); Spacer(Modifier.size(8.dp)) }

        Column(
            Modifier.widthIn(max = 280.dp)
                .background(if (mine) c.bubbleMine else if (showSender) senderTint.copy(alpha = 0.14f) else c.bubbleOther,
                    RoundedCornerShape(16.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (showSender && !mine) {
                message.sender?.name?.takeIf { it.isNotEmpty() }?.let {
                    // avatar colours are arbitrary (navy on the dark theme): keep the tint only where it reads
                    Text(it, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                        color = com.decentespresso.dcamp.ui.trix.TrixInline.legibleFg(senderTint, senderTint.copy(alpha = 0.14f), c.ink, c.bg) ?: c.ink)
                }
            }
            // "mine" bubbles render white text on the blue background — links and
            // @mentions too (their own blue/green vanished on the blue bubble).
            val bubbleColors = if (mine) c.copy(link = Color.White, accentInk = Color.White, panel = c.bubbleMine) else c.copy(panel = c.bubbleOther)
            androidx.compose.runtime.CompositionLocalProvider(com.decentespresso.dcamp.ui.theme.LocalDcampColors provides bubbleColors) {
                TranslatableText(original = message.html, translated = message.bodyTr,
                    textColor = if (mine) Color.White else c.ink)
            }
            Text(com.decentespresso.dcamp.ui.theme.RelativeTime.string(message.createdAt) +
                    (if (message.isEdited) " · " + T("edited") else ""),
                fontSize = 11.sp, color = if (mine) Color.White.copy(alpha = 0.75f) else c.muted)
        }

        if (mine) { Spacer(Modifier.size(8.dp)); Avatar(person = message.sender, size = 28.dp, onClick = openSender) }
        else {
            Spacer(Modifier.size(4.dp))
            Box(Modifier.align(Alignment.CenterVertically)) { DMMenu(message, convoID, session, onEdit, onDelete) }
            Spacer(Modifier.widthIn(min = 22.dp))
        }
    }
}
