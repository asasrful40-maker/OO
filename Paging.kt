package com.mytok.app.core

/**
 * Keyset-pagination cursor. Firestore server timestamps have micro/nano precision, so the cursor
 * keeps seconds + nanos instead of millis (millis would skip documents that share a millisecond).
 */
data class Cursor(val seconds: Long, val nanos: Int)

/** [nextCursor] == null means there are no more pages (Laravel: !hasMorePages()). */
data class Page<T>(val items: List<T>, val nextCursor: Cursor?)

object Limits {
    const val FEED_PAGE_SIZE = 8            // FeedController: paginate(8)
    const val AD_EVERY = 4                  // FeedController::AD_EVERY
    const val PROFILE_PAGE_SIZE = 18        // ProfileController: paginate(18)
    const val ADMIN_PAGE_SIZE = 20          // Admin controllers: paginate(20)
    const val COMMENTS_LIMIT = 100          // InteractionController@comments: limit(100)
    const val MESSAGES_LIMIT = 200          // ChatController: limit(200)
    const val FIRESTORE_IN_LIMIT = 30       // max values in a whereIn()

    const val MAX_VIDEO_BYTES = 100L * 1024 * 1024  // 'max:102400' KB
    const val MAX_AD_BYTES = 50L * 1024 * 1024      // 'max:51200' KB
    const val MAX_AVATAR_BYTES = 3L * 1024 * 1024   // 'max:3072' KB
    val VIDEO_MIME = setOf("video/mp4", "video/quicktime", "video/webm")
    val AD_MIME = setOf("video/mp4", "video/webm", "image/jpeg", "image/png", "image/webp")
}
