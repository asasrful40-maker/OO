package com.mytok.app.data.repository

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.mytok.app.core.AppError
import com.mytok.app.core.Cursor
import com.mytok.app.core.Limits
import com.mytok.app.core.Page
import com.mytok.app.data.local.VideoDao
import com.mytok.app.data.local.toEntity
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.User
import com.mytok.app.domain.model.Video
import com.mytok.app.domain.model.VideoDetail
import com.mytok.app.domain.repository.UserRepository
import com.mytok.app.domain.repository.VideoRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VideoRepositoryImpl @Inject constructor(
    private val db: FirebaseFirestore,
    private val storage: FirebaseStorage,
    private val userRepository: UserRepository,
    private val videoDao: VideoDao,
) : VideoRepository {

    /** VideoController@show. Visibility (active / owner / admin) is enforced by the security rules. */
    override suspend fun getVideo(id: String, viewer: User?): VideoDetail = firebaseCall {
        val snap = try {
            db.collection(Col.VIDEOS).document(id).get().await()
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) throw AppError.NotFound else throw e
        }
        if (!snap.exists()) throw AppError.NotFound
        val liked = viewer != null &&
            db.collection(Col.LIKES).document("${viewer.id}_$id").get().await().exists()
        val video = snap.toVideo(liked)
        VideoDetail(video, userRepository.getUser(video.userId))
    }

    /** ProfileController@show video grid (paginate(18)); owners also see hidden videos. */
    override suspend fun getUserVideos(userId: String, includeHidden: Boolean, cursor: Cursor?): Page<Video> =
        firebaseCall {
            var q: Query = db.collection(Col.VIDEOS).whereEqualTo("userId", userId)
            if (!includeHidden) q = q.whereEqualTo("isActive", true).whereEqualTo("ownerBanned", false)
            q = q.orderBy("createdAt", Query.Direction.DESCENDING)
            if (cursor != null) q = q.startAfter(cursor.toTimestamp())
            val docs = q.limit(Limits.PROFILE_PAGE_SIZE.toLong()).get().await().documents
            val videos = docs.map { it.toVideo() }
            videoDao.upsert(videos.map { it.toEntity() })
            Page(videos, if (docs.size >= Limits.PROFILE_PAGE_SIZE) docs.last().cursor() else null)
        }

    /** VideoController@view: increment views. Fire-and-forget (works offline, never blocks playback). */
    override suspend fun recordView(videoId: String) {
        db.collection(Col.VIDEOS).document(videoId).update("views", FieldValue.increment(1))
    }

    /**
     * VideoController@destroy. The SQL schema cascaded (cascadeOnDelete) to likes and comments;
     * Firestore doesn't, so we delete them explicitly, then the video, then the file in Storage.
     */
    override suspend fun deleteVideo(video: Video) = firebaseCall {
        val videoRef = db.collection(Col.VIDEOS).document(video.id)
        // videoOwnerId filter is what lets the security rules prove the query is allowed
        val likes = db.collection(Col.LIKES)
            .whereEqualTo("videoId", video.id)
            .whereEqualTo("videoOwnerId", video.userId)
            .get().await().documents
        val comments = videoRef.collection(Col.COMMENTS).get().await().documents

        (likes + comments).map { it.reference }.chunked(400).forEach { chunk ->
            val batch = db.batch()
            chunk.forEach { batch.delete(it) }
            batch.commit().await()
        }
        videoRef.delete().await()

        if (video.storagePath.isNotBlank()) {
            try {
                storage.reference.child(video.storagePath).delete().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { /* orphaned file is harmless; the doc is already gone */ }
        }
        videoDao.delete(video.id)
    }
}
