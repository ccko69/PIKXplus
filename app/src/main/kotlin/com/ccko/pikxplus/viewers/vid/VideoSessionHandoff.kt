package com.ccko.pikxplus.viewers.vid

import com.ccko.pikxplus.shared.data.MediaItems

/**
 * One-shot in-process handoff of a video collection to VideoViewerActivity.
 * Keeps large parcelable media lists out of Intent extras and Binder transactions.
 */
object VideoSessionHandoff {
    data class Payload(
        val media: List<MediaItems>,
        val initialIndex: Int
    )

    @Volatile
    private var pending: Payload? = null

    fun place(media: List<MediaItems>, initialIndex: Int) {
        pending = Payload(media = media, initialIndex = initialIndex)
    }

    fun clear() {
        pending = null
    }

    fun take(): Payload? {
        val payload = pending
        pending = null
        return payload
    }
}
