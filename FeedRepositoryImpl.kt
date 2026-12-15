package com.mytok.app.data.repository

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.mytok.app.core.Cursor
import com.mytok.app.core.Limits
import com.mytok.app.data.local.*
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** FeedController@index: tabs, keyset pagination, banned/inactive filtering, liked ids, ad interleaving. */
@Singleton
class FeedRepositoryImpl @Inject constructor(
    private val db: FirebaseFirestore,
    private val userRepository: UserRepository,
    private val followRepository: FollowRepository,
    private val adRepository: AdRepository,
    private val videoDao: VideoDao,
    private val userDao: UserDao,
) : FeedRepository {

    override suspend fun loadFeed(tab: FeedTab, cursor: Cursor?, viewer: User?): FeedPage = firebaseCall {
        try {
            loadOnline(tab, cursor, viewer)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline / failed first page: serve the Room cache so the app opens with content.
            if (cursor != null) throw e
            loadOffline(tab, viewer) ?: throw e
        }
    }

    private fun pageQuery(userIds: List<String>?, cursor: Cursor?): Query {
        var q: Query = db.collection(Col.VIDEOS)
            .whereEqualTo("isActive", true)
            .whereEqualTo("ownerBanned", false)          // whereHas('user', is_banned = false)
        if (userIds != null) q = q.whereIn("userId", userIds)
        q = q.orderBy("createdAt", Query.Direction.DESCENDING)
        if (cursor != null) q = q.startAfter(cursor.toTimestamp())
        return q.limit(Limits.FEED_PAGE_SIZE.toLong())
    }

    private suspend fun loadOnline(tab: FeedTab, cursor: Cursor?, viewer: User?): FeedPage {
        val pageSize = Limits.FEED_PAGE_SIZE
        val docs: List<DocumentSnapshot> = when (tab) {
            FeedTab.FOR_YOU -> pageQuery(null, cursor).get().await().documents
            FeedTab.FOLLOWING -> {
                val ids = if (viewer == null) emptyList() else followRepository.getFollowingIds().toList()
                // whereIn() accepts max 30 values -> query per chunk, merge by date, keep one page.
                ids.chunked(Limits.FIRESTORE_IN_LIMIT)
                    .flatMap { chunk -> pageQuery(chunk, cursor).get().await().documents }
                    .sortedByDescending { it.getTimestamp("createdAt") }
                    .take(pageSize)
            }
        }

        val authors = userRepository.getUsers(docs.map { it.getString("userId").orEmpty() })
        val liked = if (viewer != null && docs.isNotEmpty()) likedIds(viewer.id, docs.map { it.id }) else emptySet()

        val videos = docs.map { it.toVideo(likedByMe = it.id in liked) }
            .filter { authors[it.userId]?.isBanned == false }
        videoDao.upsert(videos.map { it.toEntity() })

        val ads = adRepository.getActiveAds().shuffled()      // inRandomOrder()
        val items = interleaveAds(videos, authors, ads)
        val next = if (docs.size >= pageSize) docs.last().cursor() else null
        return FeedPage(items, next)
    }

    /** `auth()->user()->likes()->whereIn('video_id', $ids)` */
    private suspend fun likedIds(userId: String, videoIds: List<String>): Set<String> =
        db.collection(Col.LIKES).whereEqualTo("userId", userId).whereIn("videoId", videoIds)
            .get().await().documents.mapNotNull { it.getString("videoId") }.toSet()

    /** FeedController::interleaveAds - an ad after every AD_EVERY videos. */
    private fun interleaveAds(videos: List<Video>, authors: Map<String, User>, ads: List<Ad>): List<FeedItem> {
        val out = mutableListOf<FeedItem>()
        var adIndex = 0
        videos.forEachIndexed { i, video ->
            out += FeedItem.VideoItem(video, authors.getValue(video.userId))
            if (ads.isNotEmpty() && (i + 1) % Limits.AD_EVERY == 0) {
                val ad = ads[adIndex % ads.size]
                adIndex++
                out += FeedItem.AdItem(ad, key = "a${ad.id}-${UUID.randomUUID()}")
            }
        }
        return out
    }

    private suspend fun loadOffline(tab: FeedTab, viewer: User?): FeedPage? {
        val n = Limits.FEED_PAGE_SIZE
        val rows = when (tab) {
            FeedTab.FOR_YOU -> videoDao.forYouOffline(n)
            FeedTab.FOLLOWING -> viewer?.let { videoDao.followingOffline(it.id, n) }.orEmpty()
        }
        if (rows.isEmpty()) return null
        val users = userDao.getByIds(rows.map { it.userId }.distinct()).associateBy { it.id }
        val items = rows.mapNotNull { r -> users[r.userId]?.let { FeedItem.VideoItem(r.toDomain(), it.toDomain()) } }
        return FeedPage(items, null)
    }
}
