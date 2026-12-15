package com.mytok.app.data.local

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.mytok.app.domain.model.*

/** Cached profile. Used for instant start-up, author "joins" and offline mode. */
@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val id: String,
    val name: String,
    val username: String,
    val avatar: String?,
    val bio: String?,
    val isAdmin: Boolean,
    val isBanned: Boolean,
    val createdAt: Long,
)

/** Cached video (feed / profile). likedByMe is viewer-specific and wiped on logout. */
@Entity(tableName = "videos", indices = [Index("userId"), Index("createdAt")])
data class VideoEntity(
    @PrimaryKey val id: String,
    val userId: String,
    val caption: String?,
    val videoUrl: String,
    val storagePath: String,
    val views: Long,
    val likesCount: Long,
    val commentsCount: Long,
    val isActive: Boolean,
    val ownerBanned: Boolean,
    val createdAt: Long,
    val likedByMe: Boolean,
)

/** Who the signed-in user follows (cache of the `follows` collection). */
@Entity(tableName = "follows", primaryKeys = ["followerId", "followingId"])
data class FollowEntity(val followerId: String, val followingId: String)

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val chatId: String,
    val partnerId: String,
    val lastMessage: String,
    val lastMessageAt: Long,
    val unread: Int,
)

@Entity(tableName = "messages", indices = [Index("chatId", "createdAt")])
data class MessageEntity(
    @PrimaryKey val id: String,
    val chatId: String,
    val senderId: String,
    val receiverId: String,
    val body: String,
    val createdAt: Long,
    val readAt: Long?,
)

/** Upload queue. The id doubles as the Firestore video document id. */
@Entity(tableName = "pending_uploads")
data class PendingUploadEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val localPath: String,
    val mimeType: String,
    val caption: String?,
    val status: String,
    val progress: Int,
    val error: String?,
    val createdAt: Long,
)

data class ConversationWithPartner(
    @Embedded val conversation: ConversationEntity,
    @Relation(parentColumn = "partnerId", entityColumn = "id") val partner: UserEntity?,
)

// ---------------------------------------------------------------- mappers
fun User.toEntity() = UserEntity(id, name, username, avatar, bio, isAdmin, isBanned, createdAt)
fun UserEntity.toDomain() = User(id, name, username, avatar, bio, isAdmin, isBanned, createdAt)

fun Video.toEntity() = VideoEntity(
    id, userId, caption, videoUrl, storagePath, views, likesCount, commentsCount,
    isActive, ownerBanned, createdAt, likedByMe,
)

fun VideoEntity.toDomain() = Video(
    id, userId, caption, videoUrl, storagePath, views, likesCount, commentsCount,
    isActive, ownerBanned, createdAt, likedByMe,
)

fun MessageEntity.toDomain() = Message(id, chatId, senderId, receiverId, body, createdAt, readAt)
fun Message.toEntity() = MessageEntity(id, chatId, senderId, receiverId, body, createdAt, readAt)

fun PendingUploadEntity.toDomain() = PendingUpload(
    id, caption, runCatching { UploadStatus.valueOf(status) }.getOrDefault(UploadStatus.FAILED), progress, error,
)
