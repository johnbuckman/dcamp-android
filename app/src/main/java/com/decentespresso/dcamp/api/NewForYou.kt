package com.decentespresso.dcamp.api

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * "New for you" (the home New pill, johnbuckman/dcamp-ios#11): topics with unread posts
 * (`new_for_you`), merged with unread mentions and the reaction roundup from the bell's
 * `activity_feed`, and DM conversations with unread messages. Ported from iOS
 * Models.swift (NewForYouItem / NewForYouEntry) and DcampAPI+Features.swift.
 */

/** A JSON true/false/1/0/"1" → Boolean. */
internal fun JsonElement?.looseBool(): Boolean {
    val p = this as? JsonPrimitive ?: return false
    p.booleanOrNull?.let { return it }
    p.intOrNull?.let { return it != 0 }
    return p.content.trim().let { it == "1" || it.equals("true", ignoreCase = true) }
}

/** A JSON number / numeric string → Int. */
internal fun JsonElement?.looseInt(): Int? {
    val p = this as? JsonPrimitive ?: return null
    return p.intOrNull ?: p.content.trim().toDoubleOrNull()?.toInt()
}

/** One `new_for_you` row: a topic with posts the viewer hasn't read. `latest_at` is the
 *  newest unread post; a row is marked read only up to it, so later replies stay unread. */
@Serializable
data class NewForYouItem(
    val mid: Int = 0,
    val subject: String? = null,
    val slug: String? = null,
    val projectId: Int? = null,
    val forum: String? = null,
    val unread: Int? = null,
    val isNewTopic: JsonElement? = null,
    val latestAt: Int = 0,
    /** The first unread reply; null for a topic never opened. */
    val firstUnreadCid: Int? = null,
    val latestAuthor: Person? = null,
    val preview: String? = null,
) {
    val isNew: Boolean get() = isNewTopic.looseBool()
    val unreadCount: Int get() = unread ?: 0
}

/** A `new_for_you` page. Totals cover the whole list; `snapshot` bounds a whole-list mark
 *  read; `next_cursor` ("<latest_at>,<mid>") is null on the last page. */
@Serializable
data class NewForYouPage(
    val items: List<NewForYouItem> = emptyList(),
    val totalTopics: Int? = null,
    val totalUnread: Int? = null,
    val snapshot: Int? = null,
    val nextCursor: String? = null,
)

/** One bell (`activity_feed`) item. Numbers may come as strings, so they're read loosely. */
@Serializable
data class ActivityItem(
    val kind: String? = null,
    val subject: String? = null,
    val route: String? = null,
    val createdAt: JsonElement? = null,
    val preview: String? = null,
    val read: JsonElement? = null,
    val more: JsonElement? = null,
    val ids: JsonElement? = null,
    val actor: Person? = null,
) {
    val created: Int? get() = createdAt.looseInt()
    val isRead: Boolean get() = read.looseBool()
    val moreCount: Int get() = more.looseInt() ?: 0
    /** The notification ids this item clears ("12,13"). */
    val idsCsv: String get() = (ids as? JsonPrimitive)?.content?.trim().orEmpty()
    val key: String get() = idsCsv.ifEmpty { "${kind ?: ""}|${route ?: ""}|${created ?: 0}" }
}

@Serializable
data class ActivityFeedResult(val items: List<JsonElement> = emptyList()) {
    /** Lenient: a row that can't be read is skipped instead of failing the whole feed. */
    val decoded: List<ActivityItem>
        get() = items.mapNotNull { runCatching { DcampJson.json.decodeFromJsonElement(ActivityItem.serializer(), it) }.getOrNull() }
}

/** One row of New: a topic (with any unread mentions of you in it), a mention outside New's
 *  topics (the Chat Room, say), a DM conversation with unread messages, or the bell's
 *  reaction roundup (`boostsum`). */
sealed class NewForYouEntry {
    data class Topic(val item: NewForYouItem, val mentions: List<ActivityItem>) : NewForYouEntry()
    data class Mention(val item: ActivityItem) : NewForYouEntry()
    data class Dm(val convo: DMConversation) : NewForYouEntry()
    data class Reactions(val item: ActivityItem) : NewForYouEntry()

    val id: String
        get() = when (this) {
            is Topic -> "t${item.mid}"
            is Mention -> "m${item.key}"
            is Dm -> "d${convo.id}"
            is Reactions -> "r"
        }

    /** The newest unread post's time: the list's order. */
    val time: Int
        get() = when (this) {
            is Topic -> item.latestAt
            is Mention -> item.created ?: 0
            is Dm -> convo.lastAt ?: 0
            is Reactions -> item.created ?: 0
        }

    /** The bell notification ids this row clears. */
    val mentionIDs: List<String>
        get() = when (this) {
            is Topic -> mentions.map { it.idsCsv }.filter { it.isNotEmpty() }
            is Mention -> listOf(item.idsCsv).filter { it.isNotEmpty() }
            else -> emptyList()
        }
}

// MARK: - Reactions page (`reactions_feed`)

@Serializable
data class Reactor(val person: Person? = null, val content: String? = null, val createdAt: Int? = null, val new: Int? = null)

@Serializable
data class ReactionGroup(
    val type: String? = null,
    val id: Int? = null,
    val messageId: Int? = null,
    val subject: String? = null,
    val snippet: String? = null,
    val route: String? = null,
    val count: Int = 0,
    val new: Int = 0,
    val lastAt: Int? = null,
    val reactors: List<Reactor> = emptyList(),
)

@Serializable
data class ReactionsFeed(val groups: List<ReactionGroup> = emptyList())

// MARK: - API

suspend fun DcampApi.activityFeed(limit: Int = 80): List<ActivityItem> =
    call<ActivityFeedResult>("activity_feed", mapOf("limit" to limit.toString())).decoded

/** Mark these bell notifications read. NEVER sends empty ids: that marks the WHOLE bell read. */
suspend fun DcampApi.activityReadIDs(ids: List<String>) {
    val csv = ids.filter { it.isNotEmpty() }.joinToString(",")
    if (csv.isEmpty()) return
    rawData("activity_read", mapOf("ids" to csv))
}

/** Clear the bell's reaction roundup (`activity_read boosts=1`). */
suspend fun DcampApi.activityReadReactions() {
    rawData("activity_read", mapOf("ids" to "", "boosts" to "1"))
}

/** Mark one DM conversation read without showing it: a one-message read moves its marker. */
suspend fun DcampApi.dmMarkRead(convoID: Int) {
    dmThread(convoID, limit = 1)
}

/** Topics with unread posts, newest unread first. Read-only on the server. */
suspend fun DcampApi.newForYou(limit: Int = 50, before: String? = null): NewForYouPage =
    call("new_for_you", buildMap {
        put("limit", limit.toString())
        if (before != null) put("before", before)
    })

/** Mark these rows read, each only up to the `latest_at` it showed. */
suspend fun DcampApi.newForYouRead(items: List<NewForYouItem>) {
    if (items.isEmpty()) return
    rawData("new_for_you_read", mapOf("items" to items.joinToString(",") { "${it.mid}:${it.latestAt}" }))
}

/** Mark the whole list read up to a page's `snapshot`; later posts stay unread. */
suspend fun DcampApi.newForYouReadAll(through: Int) {
    rawData("new_for_you_read", mapOf("all" to "1", "through" to through.toString()))
}

suspend fun DcampApi.reactionsFeed(): ReactionsFeed = call("reactions_feed")
