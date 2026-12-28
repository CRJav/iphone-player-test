package com.nuvio.app.features.accounthistory

/** The history sync is for the iPhone. Without a file nothing opens the gate, so nothing is ever sent. */
internal actual fun accountHistoryFiles(): AccountHistoryFiles = NoAccountHistoryFiles

private object NoAccountHistoryFiles : AccountHistoryFiles {
    override fun list(folder: String): List<String> = emptyList()
    override fun read(path: String): String? = null
    override fun write(path: String, text: String): Boolean = false
    override fun delete(path: String): Boolean = false
    override fun fullPath(path: String): String = path
}
