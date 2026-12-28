package com.nuvio.app.features.accounthistory

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** Why the sync turned itself off. Kept with the link, so that it can still be said after a restart. */
@Serializable
internal enum class HistoryStop {
    /** Another account is signed in now. */
    OTHER_ACCOUNT,

    /** The account profile is gone, or another one has its place. */
    PROFILE_CHANGED,

    /** The phone's own earlier history could not be set aside completely, or it was still in place at a start. */
    HISTORY_UNFINISHED,

    /**
     * The viewer turned the sync off, and the phone's own history isn't back yet. Written before anything is
     * moved, so no start of the app turns the sync on again; the link goes last.
     */
    TURNING_OFF,
}

/**
 * The link of one phone profile. The sync is on while [stopped] is null. No field has a default, so a
 * damaged file can't turn the sync on.
 */
@Serializable
internal data class StoredLink(val link: AccountProfileLink, val stopped: HistoryStop?)

/** One file per phone profile. The viewer's own switching off removes it, once the phone's history is back. */
internal class AccountHistoryLinks(private val files: AccountHistoryFiles) {

    /** Null when there is none or it can't be read: then the sync is off. */
    fun read(phoneProfileId: Int): StoredLink? = files.read(path(phoneProfileId))?.let {
        runCatching { historyJson.decodeFromString<StoredLink>(it) }.getOrNull()
    }

    fun write(phoneProfileId: Int, stored: StoredLink): Boolean {
        val text = historyJson.encodeToString(stored)
        return files.write(path(phoneProfileId), text) && files.read(path(phoneProfileId)) == text
    }

    /** True only when the file is gone. */
    fun remove(phoneProfileId: Int): Boolean {
        files.delete(path(phoneProfileId))
        return "$phoneProfileId$ENDING" !in files.list(LINKS_FOLDER) && files.read(path(phoneProfileId)) == null
    }

    /** By phone profile. Without those that can't be read. */
    fun all(): Map<Int, StoredLink> = buildMap {
        ids().forEach { id -> read(id)?.let { put(id, it) } }
    }

    /** The phone profiles with a file, also with one that can't be read. */
    fun ids(): List<Int> = files.list(LINKS_FOLDER).mapNotNull { it.removeSuffix(ENDING).toIntOrNull() }

    private fun path(phoneProfileId: Int) = "$LINKS_FOLDER/$phoneProfileId$ENDING"

    private companion object {
        const val ENDING = ".json"
    }
}
