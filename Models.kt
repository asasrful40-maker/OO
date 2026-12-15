package com.mytok.app.domain.model

import java.net.URLEncoder

/** App.Models.User  (id is the Firebase Auth uid instead of an auto-increment integer) */
data class User(
    val id: String,
    val name: String,
    val username: String,
    val avatar: String?,
    val bio: String?,
    val isAdmin: Boolean,
    val isBanned: Boolean,
    val createdAt: Long,
) {
    /** User::avatarUrl() */
    val avatarUrl: String
        get() = avatar?.takeIf { it.isNotBlank() }
            ?: "https://ui-avatars.com/api/?background=random&name=" + URLEncoder.encode(name, "UTF-8")
}

/** App.Models.Video */
data class Video(
    val id: String,
    val userId: String,
    val caption: String?,
    val videoUrl: String,
    val storagePath: String,
    val views: Long,
    val likesCount: Long,
    val commentsCount: Long,
    val isActive: Boolean,
    /** Denormalised "owner is banned" flag; replaces FeedController's whereHas('user', is_banned = false). */
    val ownerBanned: Boolean,
    val createdAt: Long,
    /** Viewer-specific: replaces `$likedIds` in FeedController. */
    val likedByMe: Boolean = false,
)

data class Comment(
    val id: String,
    val videoId: String,
    val userId: String,
    val body: String,
    val createdAt: Long,
    val author: User?,
)

enum class AdMediaType { VIDEO, IMAGE }

/** App.Models.Ad */
data class Ad(
    val id: String,
    val title: String,
    val advertiser: String?,
    val mediaUrl: String,
    val mediaPath: String,
    val mediaType: AdMediaType,
    val linkUrl: String,
    val isActive: Boolean,
    val impressions: Long,
    val clicks: Long,
    val createdAt: Long,
) {
    /** Ad::ctr() - click-through rate in % rounded to 2 decimals. */
    val ctr: Double
        get() = if (impressions > 0) Math.round(clicks.toDouble() / impressions * 10000) / 100.0 else 0.0
}

enum class FeedTab { FOR_YOU, FOLLOWING }

/** One cell of the feed: a video or an interleaved ad (FeedController::interleaveAds). */
sealed interface FeedItem {
    val key: String

    data class VideoItem(val video: Video, val author: User) : FeedItem {
        override val key: String get() = "v${video.id}"
    }

    data class AdItem(val ad: Ad, override val key: String) : FeedItem
}

data class FeedPage(val items: List<FeedItem>, val nextCursor: com.mytok.app.core.Cursor?)

data class VideoDetail(val video: Video, val author: User)

data class UserProfile(
    val user: User,
    val followers: Long,
    val following: Long,
    /** User::totalLikesReceived() */
    val likes: Long,
    val isFollowing: Boolean,
)

data class LikeResult(val liked: Boolean, val count: Long)
data class AddedComment(val comment: Comment, val count: Long)
data class FollowResult(val following: Boolean, val followers: Long)

data class Message(
    val id: String,
    val chatId: String,
    val senderId: String,
    val receiverId: String,
    val body: String,
    val createdAt: Long,
    val readAt: Long?,
)

data class Conversation(
    val chatId: String,
    val partner: User,
    val lastMessage: String,
    val lastMessageAt: Long,
    val unread: Int,
)

enum class UploadStatus { QUEUED, UPLOADING, DONE, FAILED }

data class PendingUpload(
    val id: String,
    val caption: String?,
    val status: UploadStatus,
    val progress: Int,
    val error: String?,
)

/** What the app knows about "who is logged in" (Auth::user() + NotBanned middleware). */
sealed interface SessionState {
    data object Loading : SessionState
    data class SignedOut(val banned: Boolean = false) : SessionState
    data class SignedIn(val user: User) : SessionState
}

// ---------------------------------------------------------------- admin
data class DashboardStats(
    val users: Long, val videos: Long, val likes: Long, val comments: Long,
    val messages: Long, val views: Long, val adImpressions: Long, val adClicks: Long,
)

data class AdminUser(val user: User, val email: String, val videosCount: Long, val followersCount: Long)
data class AdminVideo(val video: Video, val author: User?)

data class DashboardData(
    val stats: DashboardStats,
    val recentUsers: List<AdminUser>,
    val topVideos: List<Video>,
    val topAds: List<Ad>,
)

data class AdDraft(
    val title: String,
    val advertiser: String?,
    val linkUrl: String,
    val isActive: Boolean,
)
