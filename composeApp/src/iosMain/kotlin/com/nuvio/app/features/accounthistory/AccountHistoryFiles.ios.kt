package com.nuvio.app.features.accounthistory

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

internal actual fun accountHistoryFiles(): AccountHistoryFiles = IosAccountHistoryFiles

internal actual fun historyMarks(): HistoryMarks = IosHistoryMarks

/** In the same defaults as the three histories. A value there is in memory at once and stored some time later. */
private object IosHistoryMarks : HistoryMarks {
    private fun key(phoneProfileId: Int) = "account_history_mark_$phoneProfileId"

    override fun load(phoneProfileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(key(phoneProfileId))

    override fun save(phoneProfileId: Int, mark: String) {
        NSUserDefaults.standardUserDefaults.setObject(mark, forKey = key(phoneProfileId))
    }

    override fun remove(phoneProfileId: Int) =
        NSUserDefaults.standardUserDefaults.removeObjectForKey(key(phoneProfileId))

    /** Waits until all values set so far are handed to the system, which keeps them when the app is killed. */
    override fun flush(): Boolean = NSUserDefaults.standardUserDefaults.synchronize()
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private object IosAccountHistoryFiles : AccountHistoryFiles {
    private val root by lazy { "${NSHomeDirectory()}/Library/Application Support/Nuvio/AccountHistory" }

    override fun list(folder: String): List<String> =
        NSFileManager.defaultManager.contentsOfDirectoryAtPath("$root/$folder", null)
            ?.filterIsInstance<String>()
            .orEmpty()

    override fun read(path: String): String? =
        NSString.stringWithContentsOfFile("$root/$path", NSUTF8StringEncoding, null) as? String

    override fun write(path: String, text: String): Boolean {
        if (!makeFolder("$root/${path.substringBeforeLast('/')}")) return false
        val top = path.substringBefore('/')
        // The phone's own earlier history belongs in the phone's backup, the account's answers don't.
        if (top != EARLIER_FOLDER && !keepOutOfBackups("$root/$top")) return false
        // Atomically: into another file first, which then takes the place of the old one.
        return NSString.create(string = text).writeToFile("$root/$path", true, NSUTF8StringEncoding, null)
    }

    override fun delete(path: String): Boolean = NSFileManager.defaultManager.removeItemAtPath("$root/$path", null)

    override fun fullPath(path: String): String = "$root/$path"

    private fun makeFolder(path: String): Boolean =
        NSFileManager.defaultManager.fileExistsAtPath(path) ||
            NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)

    private fun keepOutOfBackups(path: String): Boolean =
        NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
}
