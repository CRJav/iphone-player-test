package com.nuvio.app.features.accounthistory

/**
 * The three repositories' way to the sync. They ask it for the epoch before they read the storage, and
 * save through [store].
 *
 * [sync] is there from the first use of this object on, because the phone's own history is recovered at the
 * first question for an epoch, before anything is read. That question can come from a repository while it
 * loads, so making [sync] must touch neither a repository nor the account. Without a link, which only the
 * viewer's switch makes, it asks the account nothing. With null here the app is as it was without a sync.
 */
internal object AccountHistory {
    val sync: AccountHistorySync? = createAccountHistorySync()

    fun epoch(phoneProfileId: Int): Long = sync?.epoch(phoneProfileId) ?: 0L

    /** Runs [save] unless the phone profile's history was exchanged since [epoch]. */
    fun store(phoneProfileId: Int, epoch: Long, save: () -> Unit) {
        val owner = sync
        if (owner == null) save() else owner.store(phoneProfileId, epoch, save)
    }

    fun isOn(phoneProfileId: Int): Boolean = sync?.linkWhenOn(phoneProfileId) != null

    /** For a tap that can delete: to be taken before anything is fetched for it. */
    fun tap(): HistoryTap? = sync?.tap()

    /**
     * Runs [change], what the tap does on the phone, and deletes [keys] in the account with it. Only for
     * the viewer's own taps: this and a title taken out of the library are the only ways to a delete there.
     */
    fun delete(tap: HistoryTap?, keys: (HistoryTap) -> Collection<HistoryKey>, change: () -> Unit) {
        val owner = sync
        if (owner == null || tap == null) return change()
        owner.delete(tap, if (tap.link == null) emptyList() else keys(tap), change)
    }
}

/** While a repository loads: its lists are half empty then, and no such save may reach the storage. */
internal const val NO_EPOCH = -1L

/** What was read from the storage ahead of time, and the epoch asked for just before. */
internal class PayloadOfEpoch<T>(val epoch: Long, val payload: T)
