package com.mytok.app.domain.repository

import android.net.Uri
import com.mytok.app.core.Cursor
import com.mytok.app.core.Page
import com.mytok.app.domain.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Auth\GoogleController + NotBanned middleware. */
interface AuthRepository {
    val session: StateFlow<SessionState>
    suspend fun signInWithGoogle(idToken: String)
    suspend fun signOut()
}

/** ProfileController + User model helpers. */
interface UserRepository {
    suspend fun getUser(id: String): User
    /** Batch "eager load" of authors (Eloquent with('user')). Falls back to the Room cache when offline. */
    suspend fun getUsers(ids: Collection<String>): Map<String, User>
    suspend fun getProfile(userId: String, viewer: User?): UserProfile
    suspend fun updateProfile(current: User, name: String, username: String, bio: String?, avatar: Uri?): User
}

/** FeedController. */
interface FeedRepository {
    suspend fun loadFeed(tab: FeedTab, cursor: Cursor?, viewer: User?): FeedPage
}

/** VideoController. */
interface VideoRepository {
    suspend fun getVideo(id: String, viewer: User?): VideoDetail
    suspend fun getUserVideos(userId: String, includeHidden: Boolean, cursor: Cursor?): Page<Video>
    suspend fun recordView(videoId: String)
    suspend fun deleteVideo(video: Video)
}

/** InteractionController (likes + comments). */
interface InteractionRepository {
    suspend fun toggleLike(videoId: String, viewer: User): LikeResult
    suspend fun getComments(videoId: String): List<Comment>
    suspend fun addComment(videoId: String, viewer: User, body: String): AddedComment
    suspend fun deleteComment(videoId: String, commentId: String)
}

/** FollowController. */
interface FollowRepository {
    fun observeFollowingIds(): Flow<Set<String>>
    suspend fun getFollowingIds(): Set<String>
    suspend fun getFollowingUsers(): List<User>
    suspend fun toggleFollow(viewer: User, targetId: String): FollowResult
}

/** ChatController - realtime (Firestore listeners) instead of 3-second polling. */
interface ChatRepository {
    fun observeConversations(): Flow<List<Conversation>>
    fun observeMessages(partnerId: String): Flow<List<Message>>
    suspend fun sendMessage(partnerId: String, body: String)
    suspend fun markRead(partnerId: String)
}

/** AdTrackingController + the public part of ads. */
interface AdRepository {
    suspend fun getActiveAds(): List<Ad>
    suspend fun trackImpression(adId: String)
    suspend fun trackClick(adId: String)
}

/** Admin\* controllers. */
interface AdminRepository {
    suspend fun dashboard(): DashboardData
    suspend fun users(query: String, cursor: Cursor?): Page<AdminUser>
    suspend fun toggleBan(target: User, me: User): Boolean
    suspend fun toggleAdmin(target: User, me: User): Boolean
    suspend fun videos(cursor: Cursor?): Page<AdminVideo>
    suspend fun toggleVideo(video: Video): Boolean
    suspend fun deleteVideo(video: Video)
    suspend fun ads(cursor: Cursor?): Page<Ad>
    suspend fun getAd(id: String): Ad
    suspend fun createAd(draft: AdDraft, media: Uri)
    suspend fun updateAd(ad: Ad, draft: AdDraft, media: Uri?)
    suspend fun toggleAd(ad: Ad): Boolean
    suspend fun deleteAd(ad: Ad)
}

/** VideoController@store, made resumable: queued in Room, executed by WorkManager. */
interface UploadRepository {
    fun observeUploads(): Flow<List<PendingUpload>>
    /** Validates (type/size), copies the file into app storage, queues the job. Returns the upload/video id. */
    suspend fun enqueue(viewer: User, video: Uri, caption: String?): String
    suspend fun retry(id: String)
    suspend fun dismiss(id: String)
    /** Called by UploadWorker. Returns true on success. */
    suspend fun runUpload(id: String): Boolean
}
