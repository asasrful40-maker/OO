package com.mytok.app.data.repository

import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.mytok.app.core.Limits
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.AddedComment
import com.mytok.app.domain.model.Comment
import com.mytok.app.domain.model.LikeResult
import com.mytok.app.domain.model.User
import com.mytok.app.domain.repository.InteractionRepository
import com.mytok.app.domain.repository.UserRepository
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InteractionRepositoryImpl @Inject constructor(
    private val db: FirebaseFirestore,
    private val userRepository: UserRepository,
) : InteractionRepository {

    /**
     * InteractionController@toggleLike.
     * likes/{uid}_{videoId} replaces unique(user_id, video_id); likesCount replaces withCount('likes').
     * The security rules only accept a count change that goes together with the like document change.
     */
    override suspend fun toggleLike(videoId: String, viewer: User): LikeResult = firebaseCall {
        val videoRef = db.collection(Col.VIDEOS).document(videoId)
        val likeRef = db.collection(Col.LIKES).document("${viewer.id}_$videoId")

        db.runTransaction { tx ->
            val like = tx.get(likeRef)
            val video = tx.get(videoRef)
            if (!video.exists()) {
                throw FirebaseFirestoreException("video not found", FirebaseFirestoreException.Code.NOT_FOUND)
            }
            val current = video.getLong("likesCount") ?: 0L
            if (like.exists()) {
                tx.delete(likeRef)
                tx.update(videoRef, "likesCount", FieldValue.increment(-1))
                LikeResult(liked = false, count = (current - 1).coerceAtLeast(0))
            } else {
                tx.set(
                    likeRef,
                    mapOf(
                        "userId" to viewer.id,
                        "videoId" to videoId,
                        "videoOwnerId" to video.getString("userId").orEmpty(),
                        "createdAt" to FieldValue.serverTimestamp(),
                    ),
                )
                tx.update(videoRef, "likesCount", FieldValue.increment(1))
                LikeResult(liked = true, count = current + 1)
            }
        }.await()
    }

    /** InteractionController@comments: latest 100, with authors. */
    override suspend fun getComments(videoId: String): List<Comment> = firebaseCall {
        val docs = db.collection(Col.VIDEOS).document(videoId).collection(Col.COMMENTS)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(Limits.COMMENTS_LIMIT.toLong())
            .get().await().documents
        val authors = userRepository.getUsers(docs.map { it.getString("userId").orEmpty() })
        docs.map {
            val uid = it.getString("userId").orEmpty()
            Comment(it.id, videoId, uid, it.getString("body").orEmpty(), it.millis("createdAt"), authors[uid])
        }
    }

    /** InteractionController@storeComment (max 500 chars). */
    override suspend fun addComment(videoId: String, viewer: User, body: String): AddedComment = firebaseCall {
        val clean = body.trim().take(500)
        require(clean.isNotEmpty()) { "empty comment" }

        val videoRef = db.collection(Col.VIDEOS).document(videoId)
        val commentRef = videoRef.collection(Col.COMMENTS).document()
        val batch = db.batch()
        batch.set(
            commentRef,
            mapOf("userId" to viewer.id, "body" to clean, "createdAt" to FieldValue.serverTimestamp()),
        )
        batch.update(videoRef, "commentsCount", FieldValue.increment(1))
        batch.commit().await()

        val count = videoRef.get().await().getLong("commentsCount") ?: 0L
        AddedComment(Comment(commentRef.id, videoId, viewer.id, clean, System.currentTimeMillis(), viewer), count)
    }

    /** InteractionController@destroyComment (owner / admin; the rules enforce who may). */
    override suspend fun deleteComment(videoId: String, commentId: String) = firebaseCall {
        val videoRef = db.collection(Col.VIDEOS).document(videoId)
        val batch = db.batch()
        batch.delete(videoRef.collection(Col.COMMENTS).document(commentId))
        batch.update(videoRef, "commentsCount", FieldValue.increment(-1))
        batch.commit().await()
        Unit
    }
}
