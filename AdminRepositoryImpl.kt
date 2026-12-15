package com.mytok.app.data.repository

import android.content.Context
import android.net.Uri
import android.webkit.URLUtil
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.mytok.app.core.*
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.AdminRepository
import com.mytok.app.domain.repository.UserRepository
import com.mytok.app.domain.repository.VideoRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Admin\DashboardController, UsersController, VideosController, AdsController. */
@Singleton
class AdminRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FirebaseFirestore,
    private val storage: FirebaseStorage,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository,
) : AdminRepository {

    private val pageSize = Limits.ADMIN_PAGE_SIZE

    // ---------------------------------------------------------------- dashboard
    override suspend fun dashboard(): DashboardData = firebaseCall {
        coroutineScope {
            val users = async { db.collection(Col.USERS).countServer() }
            val videos = async { db.collection(Col.VIDEOS).countServer() }
            val likes = async { db.collection(Col.LIKES).countServer() }
            val comments = async { db.collectionGroup(Col.COMMENTS).countServer() }
            val messages = async { db.collectionGroup(Col.MESSAGES).countServer() }
            val views = async { db.collection(Col.VIDEOS).sumServer("views") }
            val impressions = async { db.collection(Col.ADS).sumServer("impressions") }
            val clicks = async { db.collection(Col.ADS).sumServer("clicks") }
            val recent = async {
                val u = db.collection(Col.USERS).orderBy("createdAt", Query.Direction.DESCENDING).limit(8)
                    .get().await().documents.map { it.toUser() }
                val emails = emailsFor(u.map { it.id })
                u.map { AdminUser(it, emails[it.id].orEmpty(), 0, 0) }
            }
            val topVideos = async {
                db.collection(Col.VIDEOS).orderBy("views", Query.Direction.DESCENDING).limit(5)
                    .get().await().documents.map { it.toVideo() }
            }
            val topAds = async {
                db.collection(Col.ADS).orderBy("impressions", Query.Direction.DESCENDING).limit(5)
                    .get().await().documents.map { it.toAd() }
            }
            DashboardData(
                DashboardStats(
                    users.await(), videos.await(), likes.await(), comments.await(),
                    messages.await(), views.await(), impressions.await(), clicks.await(),
                ),
                recent.await(), topVideos.await(), topAds.await(),
            )
        }
    }

    // ---------------------------------------------------------------- users
    /**
     * Search is prefix-based (Firestore has no LIKE '%x%'): username / name from `users`, email from `userPrivate`.
     * Without a query the list is paginated newest-first.
     */
    override suspend fun users(query: String, cursor: Cursor?): Page<AdminUser> = firebaseCall {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            var base: Query = db.collection(Col.USERS).orderBy("createdAt", Query.Direction.DESCENDING)
            if (cursor != null) base = base.startAfter(cursor.toTimestamp())
            val docs = base.limit(pageSize.toLong()).get().await().documents
            Page(enrich(docs.map { it.toUser() }), if (docs.size >= pageSize) docs.last().cursor() else null)
        } else {
            val found = LinkedHashMap<String, User>()
            for (field in listOf("usernameLower", "nameLower")) {
                db.collection(Col.USERS).orderBy(field).startAt(q).endAt(q + "\uf8ff").limit(pageSize.toLong())
                    .get().await().documents.forEach { found[it.id] = it.toUser() }
            }
            val byEmail = db.collection(Col.USER_PRIVATE).orderBy("emailLower").startAt(q).endAt(q + "\uf8ff")
                .limit(pageSize.toLong()).get().await().documents.map { it.id }.filter { it !in found }
            userRepository.getUsers(byEmail).values.forEach { found[it.id] = it }
            Page(enrich(found.values.toList()), null)
        }
    }

    private suspend fun emailsFor(ids: List<String>): Map<String, String> =
        ids.chunked(Limits.FIRESTORE_IN_LIMIT).flatMap { chunk ->
            db.collection(Col.USER_PRIVATE).whereIn(FieldPath.documentId(), chunk).get().await().documents
        }.associate { it.id to it.getString("email").orEmpty() }

    /** withCount(['videos','followers']) */
    private suspend fun enrich(users: List<User>): List<AdminUser> = coroutineScope {
        val emails = emailsFor(users.map { it.id })
        users.map { u ->
            async {
                AdminUser(
                    u,
                    emails[u.id].orEmpty(),
                    db.collection(Col.VIDEOS).whereEqualTo("userId", u.id).countServer(),
                    db.collection(Col.FOLLOWS).whereEqualTo("followingId", u.id).countServer(),
                )
            }
        }.awaitAll()
    }

    override suspend fun toggleBan(target: User, me: User): Boolean = firebaseCall {
        if (target.id == me.id) throw AppError.CannotBanSelf
        val banned = !target.isBanned
        db.collection(Col.USERS).document(target.id).update("isBanned", banned).await()
        // Propagate to the denormalised flag that the feed query filters on.
        val videos = db.collection(Col.VIDEOS).whereEqualTo("userId", target.id).get().await().documents
        videos.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.update(it.reference, "ownerBanned", banned) }
            batch.commit().await()
        }
        banned
    }

    override suspend fun toggleAdmin(target: User, me: User): Boolean = firebaseCall {
        if (target.id == me.id) throw AppError.CannotChangeOwnAdmin
        val admin = !target.isAdmin
        db.collection(Col.USERS).document(target.id).update("isAdmin", admin).await()
        admin
    }

    // ---------------------------------------------------------------- videos
    override suspend fun videos(cursor: Cursor?): Page<AdminVideo> = firebaseCall {
        var q: Query = db.collection(Col.VIDEOS).orderBy("createdAt", Query.Direction.DESCENDING)
        if (cursor != null) q = q.startAfter(cursor.toTimestamp())
        val docs = q.limit(pageSize.toLong()).get().await().documents
        val authors = userRepository.getUsers(docs.map { it.getString("userId").orEmpty() })
        Page(
            docs.map { d -> d.toVideo().let { AdminVideo(it, authors[it.userId]) } },
            if (docs.size >= pageSize) docs.last().cursor() else null,
        )
    }

    override suspend fun toggleVideo(video: Video): Boolean = firebaseCall {
        val active = !video.isActive
        db.collection(Col.VIDEOS).document(video.id).update("isActive", active).await()
        active
    }

    override suspend fun deleteVideo(video: Video) = videoRepository.deleteVideo(video)

    // ---------------------------------------------------------------- ads
    override suspend fun ads(cursor: Cursor?): Page<Ad> = firebaseCall {
        var q: Query = db.collection(Col.ADS).orderBy("createdAt", Query.Direction.DESCENDING)
        if (cursor != null) q = q.startAfter(cursor.toTimestamp())
        val docs = q.limit(pageSize.toLong()).get().await().documents
        Page(docs.map { it.toAd() }, if (docs.size >= pageSize) docs.last().cursor() else null)
    }

    override suspend fun getAd(id: String): Ad = firebaseCall {
        val snap = db.collection(Col.ADS).document(id).get().await()
        if (!snap.exists()) throw AppError.NotFound
        snap.toAd()
    }

    override suspend fun createAd(draft: AdDraft, media: Uri) = firebaseCall {
        validate(draft)
        val up = uploadMedia(media)
        db.collection(Col.ADS).document().set(
            mapOf(
                "title" to draft.title.trim(),
                "advertiser" to draft.advertiser?.trim()?.ifBlank { null },
                "mediaUrl" to up.url,
                "mediaPath" to up.path,
                "mediaType" to up.type,
                "linkUrl" to draft.linkUrl.trim(),
                "isActive" to draft.isActive,
                "impressions" to 0L,
                "clicks" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
            ),
        ).await()
        Unit
    }

    override suspend fun updateAd(ad: Ad, draft: AdDraft, media: Uri?) = firebaseCall {
        validate(draft)
        val updates = mutableMapOf<String, Any?>(
            "title" to draft.title.trim(),
            "advertiser" to draft.advertiser?.trim()?.ifBlank { null },
            "linkUrl" to draft.linkUrl.trim(),
            "isActive" to draft.isActive,
        )
        val up = media?.let { uploadMedia(it) }
        if (up != null) {
            updates["mediaUrl"] = up.url
            updates["mediaPath"] = up.path
            updates["mediaType"] = up.type
        }
        db.collection(Col.ADS).document(ad.id).update(updates).await()
        if (up != null) deleteQuietly(ad.mediaPath)   // Storage::delete(old media)
        Unit
    }

    override suspend fun toggleAd(ad: Ad): Boolean = firebaseCall {
        val active = !ad.isActive
        db.collection(Col.ADS).document(ad.id).update("isActive", active).await()
        active
    }

    override suspend fun deleteAd(ad: Ad) = firebaseCall {
        db.collection(Col.ADS).document(ad.id).delete().await()
        deleteQuietly(ad.mediaPath)
    }

    // ---------------------------------------------------------------- helpers
    private fun validate(d: AdDraft) {
        if (d.title.isBlank() || d.title.length > 120) throw AppError.TitleRequired
        if (!URLUtil.isNetworkUrl(d.linkUrl.trim()) || d.linkUrl.length > 500) throw AppError.InvalidUrl
    }

    private data class Uploaded(val url: String, val path: String, val type: String)

    private suspend fun uploadMedia(uri: Uri): Uploaded {
        val info = context.mediaInfo(uri)
        if (info.mimeType !in Limits.AD_MIME || info.sizeBytes > Limits.MAX_AD_BYTES) throw AppError.AdMedia
        val path = "ads/${UUID.randomUUID()}.${extensionFor(info.mimeType)}"
        val ref = storage.reference.child(path)
        ref.putFile(uri, StorageMetadata.Builder().setContentType(info.mimeType).build()).await()
        return Uploaded(
            ref.downloadUrl.await().toString(), path,
            if (info.mimeType.startsWith("video/")) "video" else "image",
        )
    }

    private suspend fun deleteQuietly(path: String) {
        if (path.isBlank()) return
        try { storage.reference.child(path).delete().await() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }
}
