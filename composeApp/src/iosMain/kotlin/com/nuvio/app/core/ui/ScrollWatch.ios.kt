package com.nuvio.app.core.ui

import coil3.EventListener
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.request.SuccessResult
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** Tells [ScrollWatch] where the pictures come from, how long they take to decode, and of garbage collections. */
@OptIn(kotlin.native.runtime.NativeRuntimeApi::class, ExperimentalStdlibApi::class)
internal fun ImageLoader.Builder.watchPictures(): ImageLoader.Builder {
    ScrollWatch.garbageCollections = { kotlin.native.runtime.GC.lastGCInfo?.epoch ?: 0L }
    return eventListenerFactory { PictureWatch() }
}

/** One for each request. */
private class PictureWatch : EventListener() {
    private var decodingSince: TimeMark? = null

    override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
        decodingSince = if (ScrollWatch.isWatching) TimeSource.Monotonic.markNow() else null
    }

    override fun decodeEnd(request: ImageRequest, decoder: Decoder, options: Options, result: DecodeResult?) {
        val since = decodingSince ?: return
        ScrollWatch.note(ScrollEvent.DECODE, since.elapsedNow().inWholeNanoseconds)
    }

    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
        ScrollWatch.note(
            when (result.dataSource) {
                DataSource.MEMORY_CACHE, DataSource.MEMORY -> ScrollEvent.FROM_MEMORY
                DataSource.DISK -> ScrollEvent.FROM_DISK
                DataSource.NETWORK -> ScrollEvent.FROM_NETWORK
            },
        )
    }
}
