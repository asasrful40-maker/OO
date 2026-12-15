package com.mytok.app.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.mytok.app.core.AppError
import com.mytok.app.data.local.FollowDao
import com.mytok.app.data.local.FollowEntity
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.FollowResult
import com.mytok.app.domain.model.User
import com.mytok.app.domain.repository.FollowRepository
import com.mytok.app.domain.repository.UserRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/** FollowController + User::following(). follows/{followerId}_{followingId} replaces the pivot table. */
@Singleton
class FollowRepositoryImpl @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val userRepository: UserRepository,
    private val followDao: FollowDao,
) : FollowRepository {

    override fun observeFollowingIds(): Flow<Set<String>> {
        val uid = auth.currentUser?.uid ?: return flowOf(emptySet())
        return db.collection(Col.FOLLOWS).whereEqualTo("followerId", uid).snapshotFlow()
            .map { snap -> snap.documents.mapNotNull { it.getString("followingId") }.toSet() }
            .onEach { followDao.replace(uid, it.toList()) }
            .catch { emit(followDao.getFollowingIds(uid).toSet()) }
    }

    override suspend fun getFollowingIds(): Set<String> {
        val uid = auth.currentUser?.uid ?: return emptySet()
        return try {
            val ids = db.collection(Col.FOLLOWS).whereEqualTo("followerId", uid).get().await()
                .documents.mapNotNull { it.getString("followingId") }
            followDao.replace(uid, ids)
            ids.toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            followDao.getFollowingIds(uid).toSet()
        }
    }

    override suspend fun getFollowingUsers(): List<User> =
        userRepository.getUsers(getFollowingIds()).values.sortedBy { it.username }

    override suspend fun toggleFollow(viewer: User, targetId: String): FollowResult = firebaseCall {
        if (viewer.id == targetId) throw AppError.CannotFollowSelf
        val ref = db.collection(Col.FOLLOWS).document("${viewer.id}_$targetId")
        val exists = ref.get().await().exists()
        if (exists) {
            ref.delete().await()
            followDao.delete(viewer.id, targetId)
        } else {
            ref.set(
                mapOf(
                    "followerId" to viewer.id,
                    "followingId" to targetId,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()
            followDao.insert(FollowEntity(viewer.id, targetId))
        }
        val followers = db.collection(Col.FOLLOWS).whereEqualTo("followingId", targetId).countServer()
        FollowResult(following = !exists, followers = followers)
    }
}
