package com.mytok.app.data.repository

import android.content.Context
import android.net.Uri
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.mytok.app.core.AppError
import com.mytok.app.core.Limits
import com.mytok.app.data.local.UserDao
import com.mytok.app.data.local.toDomain
import com.mytok.app.data.local.toEntity
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.User
import com.mytok.app.domain.model.UserProfile
import com.mytok.app.domain.repository.UserRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class UserRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FirebaseFirestore,
    private val storage: FirebaseStorage,
    private val userDao: UserDao,
) : UserRepository {

    override suspend fun getUser(id: String): User = firebaseCall {
        try {
            val snap = db.collection(Col.USERS).document(id).get().await()
            if (!snap.exists()) throw AppError.NotFound
            snap.toUser().also { userDao.upsert(listOf(it.toEntity())) }
        } catch (e: FirebaseFirestoreException) {
            userDao.get(id)?.toDomain() ?: throw e   // offline fallback
        }
    }

    override suspend fun getUsers(ids: Collection<String>): Map<String, User> = firebaseCall {
        val unique = ids.filter { it.isNotBlank() }.toSet()
        if (unique.isEmpty()) return@firebaseCall emptyMap()
        try {
            val result = LinkedHashMap<String, User>()
            unique.chunked(Limits.FIRESTORE_IN_LIMIT).forEach { chunk ->
                db.collection(Col.USERS).whereIn(FieldPath.documentId(), chunk).get().await()
                    .documents.forEach { result[it.id] = it.toUser() }
            }
            userDao.upsert(result.values.map { it.toEntity() })
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val cached = userDao.getByIds(unique.toList()).associate { it.id to it.toDomain() }
            if (cached.isEmpty()) throw e else cached
        }
    }

    /** ProfileController@show - stats come from aggregation queries, exactly like withCount()/count(). */
    override suspend fun getProfile(userId: String, viewer: User?): UserProfile = firebaseCall {
        val user = getUser(userId)
        if (user.isBanned && viewer?.isAdmin != true) throw AppError.NotFound // abort_if(banned && !admin, 404)

        val seesHidden = viewer != null && (viewer.id == userId || viewer.isAdmin)

        coroutineScope {
            val followers = async {
                safeCount { db.collection(Col.FOLLOWS).whereEqualTo("followingId", userId).countServer() }
            }
            val following = async {
                safeCount { db.collection(Col.FOLLOWS).whereEqualTo("followerId", userId).countServer() }
            }
            // User::totalLikesReceived() = sum of likes over the user's videos.
            // (Non-owners can only read visible videos, so hidden videos' likes aren't included for them.)
            val likes = async {
                safeCount {
                    var q: Query = db.collection(Col.VIDEOS).whereEqualTo("userId", userId)
                    if (!seesHidden) q = q.whereEqualTo("isActive", true).whereEqualTo("ownerBanned", false)
                    q.sumServer("likesCount")
                }
            }
            val isFollowing = async {
                viewer != null && viewer.id != userId &&
                    db.collection(Col.FOLLOWS).document("${viewer.id}_$userId").get().await().exists()
            }
            UserProfile(user, followers.await(), following.await(), likes.await(), isFollowing.await())
        }
    }

    private suspend fun safeCount(block: suspend () -> Long): Long = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        0L // offline: show the profile without stats instead of failing the whole screen
    }

    /** ProfileController@update. */
    override suspend fun updateProfile(
        current: User, name: String, username: String, bio: String?, avatar: Uri?,
    ): User = firebaseCall {
        val cleanName = name.trim()
        val cleanUsername = username.trim()
        if (cleanName.isEmpty() || cleanName.length > 60) throw AppError.NameRequired
        if (cleanUsername.length > 24 || !USERNAME_REGEX.matches(cleanUsername)) throw AppError.UsernameInvalid
        val cleanBio = bio?.trim()?.takeIf { it.isNotEmpty() }?.take(255)

        // 1) upload the new avatar first (Storage)
        var newAvatarUrl: String? = null
        var newAvatarPath: String? = null
        if (avatar != null) {
            val info = context.mediaInfo(avatar)
            if (!info.mimeType.startsWith("image/")) throw AppError.AvatarType
            if (info.sizeBytes > Limits.MAX_AVATAR_BYTES) throw AppError.AvatarSize
            val path = "avatars/${current.id}/${UUID.randomUUID()}.${extensionFor(info.mimeType)}"
            val ref = storage.reference.child(path)
            ref.putFile(avatar, StorageMetadata.Builder().setContentType(info.mimeType).build()).await()
            newAvatarUrl = ref.downloadUrl.await().toString()
            newAvatarPath = path
        }

        // 2) username claim + profile write in one transaction (Rule::unique('users')->ignore($user->id))
        val userRef = db.collection(Col.USERS).document(current.id)
        val newLower = cleanUsername.lowercase()
        val outcome = db.runTransaction { tx ->
            val snap = tx.get(userRef)
            val oldLower = snap.getString("usernameLower").orEmpty()
            if (newLower != oldLower) {
                val claim = db.collection(Col.USERNAMES).document(newLower)
                if (tx.get(claim).exists()) {
                    return@runTransaction ProfileTx(taken = true, oldAvatarPath = null)
                }
                tx.set(claim, mapOf("uid" to current.id))
                if (oldLower.isNotEmpty()) tx.delete(db.collection(Col.USERNAMES).document(oldLower))
            }
            val updates = mutableMapOf<String, Any?>(
                "name" to cleanName,
                "nameLower" to cleanName.lowercase(),
                "username" to cleanUsername,
                "usernameLower" to newLower,
                "bio" to cleanBio,
            )
            if (newAvatarUrl != null) {
                updates["avatar"] = newAvatarUrl
                updates["avatarPath"] = newAvatarPath
            }
            tx.update(userRef, updates)
            ProfileTx(taken = false, oldAvatarPath = snap.getString("avatarPath"))
        }.await()

        if (outcome.taken) {
            newAvatarPath?.let { deleteQuietly(it) }
            throw AppError.UsernameTaken
        }
        if (newAvatarPath != null) outcome.oldAvatarPath?.let { deleteQuietly(it) } // Storage::delete(old avatar)

        current.copy(
            name = cleanName,
            username = cleanUsername,
            bio = cleanBio,
            avatar = newAvatarUrl ?: current.avatar,
        ).also { userDao.upsert(listOf(it.toEntity())) }
    }

    private suspend fun deleteQuietly(path: String) {
        try { storage.reference.child(path).delete().await() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }

    private data class ProfileTx(val taken: Boolean, val oldAvatarPath: String?)

    private companion object {
        /** alpha_dash (unicode letters / numbers / dashes / underscores) */
        val USERNAME_REGEX = Regex("^[\\p{L}\\p{N}_-]+$")
    }
}
