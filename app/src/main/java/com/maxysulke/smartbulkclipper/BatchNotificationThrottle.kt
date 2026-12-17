package com.maxysulke.smartbulkclipper

/** Rate-limits notification refreshes while retaining meaningful progress and stage changes. */
internal object BatchNotificationThrottle {
    private const val MIN_INTERVAL_MS = 500L

    fun shouldPost(
        nowMs: Long,
        lastPostedAtMs: Long,
        lastPercent: Int,
        lastMessage: String,
        currentPercent: Int,
        currentMessage: String
    ): Boolean {
        if (lastPostedAtMs <= 0L) return true
        if (currentPercent == lastPercent && currentMessage == lastMessage) return false
        return nowMs - lastPostedAtMs >= MIN_INTERVAL_MS
    }
}
