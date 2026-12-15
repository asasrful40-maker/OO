package com.mytok.app.data.remote

import com.google.firebase.Timestamp
import com.google.firebase.firestore.AggregateField
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.storage.StorageException
import com.mytok.app.core.AppError
import com.mytok.app.core.Cursor
import com.mytok.app.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import java.io.IOException

/** Collection / field names. One place, so the rules, indexes and code can't drift apart. */
object Col {
    const val USERS = "users"
    const val USER_PRIVATE = "userPrivate"
    const val USERNAMES = "usernames"
    const val VIDEOS = "videos"
    const val COMMENTS = "comments"      // videos/{id}/comments
    const val LIKES = "likes"            // {uid}_{videoId}
    const val FOLLOWS = "follows"        // {followerId}_{followingId}
    const val CHATS = "chats"            // sorted "{uidA}_{uidB}"
    const val MESSAGES = "messages"      // chats/{id}/messages
    const val ADS = "ads"
}

fun chatIdOf(a: String, b: String): String = listOf(a, b).sorted().joinToString("_")

// ---------------------------------------------------------------- realtime
fun Query.snapshotFlow(): Flow<QuerySnapshot> = callbackFlow {
    val registration = addSnapshotListener { snapshot, error ->
        if (error != null) close(error) else if (snapshot != null) trySend(snapshot)
    }
    awaitClose { registration.remove() }
}

fun DocumentReference.snapshotFlow(): Flow<DocumentSnapshot> = callbackFlow {
    val registration = addSnapshotListener { snapshot, error ->
        if (error != null) close(error) else if (snapshot != null) trySend(snapshot)
    }
    awaitClose { registration.remove() }
}

// ---------------------------------------------------------------- aggregation (Eloquent count()/sum())
suspend fun Query.countServer(): Long = count().get(AggregateSource.SERVER).await().count

suspend fun Query.sumServer(field: String): Long {
    val agg = AggregateField.sum(field)
    return aggregate(agg).get(AggregateSource.SERVER).await().getLong(agg) ?: 0L
}

// ---------------------------------------------------------------- snapshot -> domain
internal fun DocumentSnapshot.millis(field: String): Long =
    getTimestamp(field, ServerTimestampBehavior.ESTIMATE)?.toDate()?.time ?: 0L

internal fun DocumentSnapshot.cursor(field: String = "createdAt"): Cursor? =
    getTimestamp(field, ServerTimestampBehavior.ESTIMATE)?.let { Cursor(it.seconds, it.nanoseconds) }

internal fun Cursor.toTimestamp() = Timestamp(seconds, nanos)

internal fun DocumentSnapshot.toUser() = User(
    id = id,
    name = getString("name").orEmpty(),
    username = getString("username").orEmpty(),
    avatar = getString("avatar"),
    bio = getString("bio"),
    isAdmin = getBoolean("isAdmin") == true,
    isBanned = getBoolean("isBanned") == true,
    createdAt = millis("createdAt"),
)

internal fun DocumentSnapshot.toVideo(likedByMe: Boolean = false) = Video(
    id = id,
    userId = getString("userId").orEmpty(),
    caption = getString("caption"),
    videoUrl = getString("videoUrl").orEmpty(),
    storagePath = getString("storagePath").orEmpty(),
    views = getLong("views") ?: 0L,
    likesCount = getLong("likesCount") ?: 0L,
    commentsCount = getLong("commentsCount") ?: 0L,
    isActive = getBoolean("isActive") != false,
    ownerBanned = getBoolean("ownerBanned") == true,
    createdAt = millis("createdAt"),
    likedByMe = likedByMe,
)

internal fun DocumentSnapshot.toAd() = Ad(
    id = id,
    title = getString("title").orEmpty(),
    advertiser = getString("advertiser"),
    mediaUrl = getString("mediaUrl").orEmpty(),
    mediaPath = getString("mediaPath").orEmpty(),
    mediaType = if (getString("mediaType") == "image") AdMediaType.IMAGE else AdMediaType.VIDEO,
    linkUrl = getString("linkUrl").orEmpty(),
    isActive = getBoolean("isActive") != false,
    impressions = getLong("impressions") ?: 0L,
    clicks = getLong("clicks") ?: 0L,
    createdAt = millis("createdAt"),
)

internal fun DocumentSnapshot.toMessage(chatId: String) = Message(
    id = id,
    chatId = chatId,
    senderId = getString("senderId").orEmpty(),
    receiverId = getString("receiverId").orEmpty(),
    body = getString("body").orEmpty(),
    createdAt = millis("createdAt"),
    readAt = getTimestamp("readAt", ServerTimestampBehavior.ESTIMATE)?.toDate()?.time,
)

// ---------------------------------------------------------------- error mapping
/**
 * Runs [block] and converts SDK exceptions into [AppError]s.
 * PERMISSION_DENIED is what a failed security rule looks like - the equivalent of Laravel's 403/404.
 */
suspend fun <T> firebaseCall(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: AppError) {
    throw e
} catch (e: Exception) {
    throw e.toAppError()
}

fun Throwable.toAppError(): AppError = when (this) {
    is AppError -> this
    is FirebaseFirestoreException -> when (code) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED -> AppError.Forbidden
        FirebaseFirestoreException.Code.NOT_FOUND -> AppError.NotFound
        FirebaseFirestoreException.Code.UNAVAILABLE,
        FirebaseFirestoreException.Code.DEADLINE_EXCEEDED -> AppError.Network
        else -> AppError.Unknown(this)
    }
    is StorageException -> when (errorCode) {
        StorageException.ERROR_NOT_AUTHORIZED -> AppError.Forbidden
        StorageException.ERROR_OBJECT_NOT_FOUND -> AppError.NotFound
        StorageException.ERROR_RETRY_LIMIT_EXCEEDED -> AppError.Network
        else -> AppError.Unknown(this)
    }
    is IOException -> AppError.Network
    else -> AppError.Unknown(this)
}
