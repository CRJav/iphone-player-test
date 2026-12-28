package com.nuvio.app.features.accounthistory

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.time.Instant

/** The folders below the history's own one. Only [EARLIER_FOLDER] may be part of the phone's backup. */
internal const val COPIES_FOLDER = "copies"
internal const val QUEUE_FOLDER = "queue"
internal const val EARLIER_FOLDER = "earlier"
internal const val HIDDEN_FOLDER = "hidden"
internal const val LINKS_FOLDER = "links"

/**
 * Text files in a folder of the history's own in Application Support. Paths start below that folder. A
 * failure is an answer here, never an exception.
 */
internal interface AccountHistoryFiles {
    /** The names in [folder]; empty when it isn't there. */
    fun list(folder: String): List<String>

    /** Null when there is no such file or it can't be read. */
    fun read(path: String): String?

    /** Writes the whole file or leaves the old one as it was. */
    fun write(path: String, text: String): Boolean

    /** One file, or a folder with everything in it. */
    fun delete(path: String): Boolean

    /** The full path for the share sheet. */
    fun fullPath(path: String): String
}

/** This phone's own storage. Where the platform has none, nothing can be saved and so nothing is ever sent. */
internal expect fun accountHistoryFiles(): AccountHistoryFiles

internal class AccountHistoryCopyFile(val name: String, val fullPath: String)

/** The account's answers as they came, one file per complete read, so that the viewer can go back to them. */
internal class AccountHistoryCopies(private val files: AccountHistoryFiles) {

    /** True only when the file is there and reads back the same. Nothing is ever overwritten. */
    fun save(link: AccountProfileLink, atMs: Long, text: String): Boolean {
        val folder = folder(link)
        val before = names(folder)
        val number = (before.lastOrNull()?.let(::numberOf) ?: 0) + 1
        val name = "nuvio-history-${number.toString().padStart(NUMBER_LENGTH, '0')}-${dateOf(atMs)}.json"
        val path = "$folder/$name"
        if (name in files.list(folder)) return false
        if (!files.write(path, text) || files.read(path) != text) {
            files.delete(path)
            return false
        }
        val all = before + name
        val kept = all.take(1) + all.takeLast(NEWEST_KEPT)
        all.filterNot { it in kept }.forEach { files.delete("$folder/$it") }
        return true
    }

    /**
     * Whether the newest copy that can be read holds any entry. Copies from before [AccountProfileLink.turnedOnAtMs]
     * don't count: turning the sync off and on is how the viewer says that an empty account is right.
     */
    fun lastHadRows(link: AccountProfileLink): Boolean {
        val folder = folder(link)
        return names(folder).asReversed().firstNotNullOfOrNull { name ->
            files.read("$folder/$name")?.let { hadRows(link, it) }
        } == true
    }

    /** Null: not readable. */
    private fun hadRows(link: AccountProfileLink, text: String): Boolean? = runCatching {
        val copy = historyJson.parseToJsonElement(text).jsonObject
        copy.getValue("read_at").jsonPrimitive.long >= link.turnedOnAtMs && HistoryKind.entries.any { kind ->
            copy.getValue("${kind.name.lowercase()}_answers").jsonArray.any { page -> page.jsonArray.isNotEmpty() }
        }
    }.getOrNull()

    /** Oldest first. */
    fun list(link: AccountProfileLink): List<AccountHistoryCopyFile> {
        val folder = folder(link)
        return names(folder).map { AccountHistoryCopyFile(it, files.fullPath("$folder/$it")) }
    }

    private fun folder(link: AccountProfileLink) = "$COPIES_FOLDER/${link.fileKey}"

    private fun names(folder: String): List<String> =
        files.list(folder).filter { NAME.matches(it) }.sortedBy(::numberOf)

    /** The order of the reads; the phone's clock may have been wrong in between. */
    private fun numberOf(name: String): Int = NAME.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun dateOf(atMs: Long): String =
        Instant.fromEpochMilliseconds(atMs).toString().take(DATE_LENGTH).replace(":", "").replace('T', '-')

    private companion object {
        const val NEWEST_KEPT = 5
        const val NUMBER_LENGTH = 5
        const val DATE_LENGTH = 19 // 2026-12-28T15:30:12
        val NAME = Regex("nuvio-history-(\\d+)-.+\\.json")
    }
}
