package com.mytok.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(users: List<UserEntity>)

    @Query("SELECT * FROM users WHERE id = :id")
    suspend fun get(id: String): UserEntity?

    @Query("SELECT * FROM users WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<UserEntity>
}

@Dao
interface VideoDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(videos: List<VideoEntity>)

    /** Offline "For You": newest visible videos we have cached. */
    @Query("SELECT * FROM videos WHERE isActive = 1 AND ownerBanned = 0 ORDER BY createdAt DESC LIMIT :limit")
    suspend fun forYouOffline(limit: Int): List<VideoEntity>

    /** Offline "Following": cached videos by people the signed-in user follows. */
    @Query(
        "SELECT * FROM videos WHERE isActive = 1 AND ownerBanned = 0 " +
            "AND userId IN (SELECT followingId FROM follows WHERE followerId = :me) " +
            "ORDER BY createdAt DESC LIMIT :limit"
    )
    suspend fun followingOffline(me: String, limit: Int): List<VideoEntity>

    @Query("DELETE FROM videos WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
abstract class FollowDao {
    @Query("SELECT followingId FROM follows WHERE followerId = :me")
    abstract suspend fun getFollowingIds(me: String): List<String>

    @Query("DELETE FROM follows WHERE followerId = :me")
    abstract suspend fun deleteAllFor(me: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertAll(rows: List<FollowEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(row: FollowEntity)

    @Query("DELETE FROM follows WHERE followerId = :me AND followingId = :target")
    abstract suspend fun delete(me: String, target: String)

    @Transaction
    open suspend fun replace(me: String, ids: List<String>) {
        deleteAllFor(me)
        insertAll(ids.map { FollowEntity(me, it) })
    }
}

@Dao
interface ConversationDao {
    @Transaction
    @Query("SELECT * FROM conversations ORDER BY lastMessageAt DESC")
    fun observeWithPartner(): Flow<List<ConversationWithPartner>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<ConversationEntity>)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE chatId = :chatId ORDER BY createdAt ASC")
    fun observe(chatId: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rows: List<MessageEntity>)
}

@Dao
interface UploadDao {
    @Query("SELECT * FROM pending_uploads ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PendingUploadEntity>>

    @Query("SELECT * FROM pending_uploads WHERE id = :id")
    suspend fun get(id: String): PendingUploadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: PendingUploadEntity)

    @Query("UPDATE pending_uploads SET status = :status, progress = :progress, error = :error WHERE id = :id")
    suspend fun update(id: String, status: String, progress: Int, error: String?)

    @Query("UPDATE pending_uploads SET progress = :progress WHERE id = :id")
    suspend fun updateProgress(id: String, progress: Int)

    @Query("DELETE FROM pending_uploads WHERE id = :id")
    suspend fun delete(id: String)
}
