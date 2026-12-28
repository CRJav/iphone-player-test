package com.nuvio.app.features.accounthistory

import com.nuvio.app.features.watched.normalizeWatchedMarkedAtEpochMs
import com.nuvio.app.features.watchprogress.buildWatchProgressKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal val historyJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

private val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")

/**
 * The account profile one phone profile is connected to, by its own id and its place in the list.
 * [turnedOnAtMs] is when the viewer turned the sync on; nothing from before it ever goes up.
 */
@Serializable
internal data class AccountProfileLink(
    val accountId: String,
    val profileId: String,
    val profileIndex: Int,
    val turnedOnAtMs: Long,
) {
    init {
        // Both are part of file names.
        require(SAFE_ID.matches(accountId) && SAFE_ID.matches(profileId)) { "Not an id of the account" }
    }

    /** Names this account profile in the phone's files; the two ids say nothing about the viewer. */
    val fileKey: String get() = "${accountId}_${profileId}_$profileIndex"

    override fun toString(): String = "AccountProfileLink(<redacted>)"
}

/** What the account tells two entries apart by. [id] is the progress key for progress, else the title's id. */
@Serializable
internal data class HistoryKey(
    val kind: HistoryKind,
    val id: String,
    val type: String = "",
    val season: Int? = null,
    val episode: Int? = null,
) {
    /** The account finds a watched mark without its type, and a library title without regard to capitals. */
    val identity: String
        get() = when (kind) {
            HistoryKind.PROGRESS -> "progress|$id"
            HistoryKind.WATCHED -> "watched|$id|$season|$episode"
            HistoryKind.LIBRARY -> "library|${type.trim().lowercase()}|${id.trim()}"
        }

    override fun toString(): String = "HistoryKey(<redacted>)"

    companion object {
        fun progress(progressKey: String) = HistoryKey(HistoryKind.PROGRESS, progressKey)

        fun watched(contentId: String, season: Int?, episode: Int?) =
            HistoryKey(HistoryKind.WATCHED, contentId, season = season, episode = episode)

        fun library(contentId: String, contentType: String) =
            HistoryKey(HistoryKind.LIBRARY, contentId, type = contentType)
    }
}

/** The key as the TV app sends it in a delete: numbers that aren't there are left out. */
internal fun HistoryKey.toDeleteJson(): JsonElement = when (kind) {
    HistoryKind.PROGRESS -> JsonPrimitive(id)
    HistoryKind.WATCHED -> buildJsonObject {
        put("content_id", id)
        season?.let { put("season", it) }
        episode?.let { put("episode", it) }
    }
    HistoryKind.LIBRARY -> buildJsonObject {
        put("content_id", id)
        put("content_type", type)
    }
}

/** One entry of the account; [json] is the row as it came. */
internal class HistoryRow(
    val key: HistoryKey,
    val contentId: String,
    val season: Int?,
    val episode: Int?,
    val timeMs: Long,
    val json: JsonObject,
)

/** One step in the account's list of changes; [row] is null when the entry was deleted. */
internal class HistoryChange(val eventId: Long, val key: HistoryKey, val row: HistoryRow?)

internal class AccountAnswerUnreadable : IllegalStateException("The account's answer can't be used")

/** All rows of an answer. Anything but a list of complete rows throws: half a read is no read. */
internal fun historyRows(kind: HistoryKind, body: String): List<HistoryRow> =
    jsonRows(body).map { historyRow(kind, it) }

internal fun historyRow(kind: HistoryKind, json: JsonObject): HistoryRow {
    json.text("content_type")
    val time = when (kind) {
        HistoryKind.PROGRESS -> json.number("last_watched")
        HistoryKind.WATCHED -> normalizeWatchedMarkedAtEpochMs(json.number("watched_at"))
        HistoryKind.LIBRARY -> json.number("added_at")
    }
    return HistoryRow(
        key = historyKey(kind, json),
        contentId = json.text("content_id"),
        season = json.numberOrNull("season"),
        episode = json.numberOrNull("episode"),
        timeMs = time,
        json = json,
    )
}

internal fun historyChanges(kind: HistoryKind, body: String): List<HistoryChange> =
    jsonRows(body).map { json ->
        val row = when (json.text("operation").lowercase()) {
            "upsert" -> historyRow(kind, json)
            "delete" -> null
            else -> throw AccountAnswerUnreadable()
        }
        HistoryChange(json.number("event_id"), row?.key ?: historyKey(kind, json), row)
    }

private fun historyKey(kind: HistoryKind, json: JsonObject): HistoryKey = when (kind) {
    HistoryKind.PROGRESS -> HistoryKey.progress(
        (json["progress_key"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
            ?: buildWatchProgressKey(json.text("content_id"), json.numberOrNull("season"), json.numberOrNull("episode")),
    )
    HistoryKind.WATCHED ->
        HistoryKey.watched(json.text("content_id"), json.numberOrNull("season"), json.numberOrNull("episode"))
    HistoryKind.LIBRARY -> HistoryKey.library(json.text("content_id"), json.text("content_type"))
}

private fun jsonRows(body: String): List<JsonObject> {
    val rows = historyJson.parseToJsonElement(body) as? JsonArray ?: throw AccountAnswerUnreadable()
    return rows.map { it as? JsonObject ?: throw AccountAnswerUnreadable() }
}

private fun JsonObject.text(name: String): String =
    (this[name] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
        ?: throw AccountAnswerUnreadable()

private fun JsonObject.number(name: String): Long =
    (this[name] as? JsonPrimitive)?.longOrNull ?: throw AccountAnswerUnreadable()

private fun JsonObject.numberOrNull(name: String): Int? {
    val value = this[name] ?: return null
    if (value == JsonNull) return null
    return (value as? JsonPrimitive)?.intOrNull ?: throw AccountAnswerUnreadable()
}
