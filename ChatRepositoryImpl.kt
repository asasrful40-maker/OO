package com.mytok.app.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.SetOptions
import com.mytok.app.core.AppError
import com.mytok.app.core.Limits
import com.mytok.app.data.local.*
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.Conversation
import com.mytok.app.domain.model.Message
import com.mytok.app.domain.repository.ChatRepository
import com.mytok.app.domain.repository.UserRepository
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ChatController, but realtime: Firestore snapshot listeners write into Room, and the UI observes Room.
 * (The Laravel version polled /chat/{user}/poll every 3 seconds.)
 *
 *  chats/{uidA_uidB}                participants[], lastMessage, lastMessageAt, unread{uid: n}
 *  chats/{uidA_uidB}/messages/{id}  senderId, receiverId, body, createdAt, readAt
 */
@Singleton
class ChatRepositoryImpl @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val userRepository: UserRepository,
    private val conversationDao: ConversationDao,
    private val messageDao: MessageDao,
) : ChatRepository {

    private val me: String? get() = auth.currentUser?.uid

    /** ChatController@index - conversations sorted by last message, with unread counts. */
    override fun observeConversations(): Flow<List<Conversation>> {
        val uid = me ?: return flowOf(emptyList())

        val sync = db.collection(Col.CHATS)
            .whereArrayContains("participants", uid)
            .orderBy("lastMessageAt", Query.Direction.DESCENDING)
            .snapshotFlow()
            .onEach { persistConversations(uid, it) }
            .catch { /* offline: Room keeps serving the last known list */ }
            .filter { false }
            .map { emptyList<Conversation>() }

        val local = conversationDao.observeWithPartner().map { rows ->
            rows.mapNotNull { r ->
                r.partner?.let {
                    Conversation(r.conversation.chatId, it.toDomain(), r.conversation.lastMessage,
                        r.conversation.lastMessageAt, r.conversation.unread)
                }
            }
        }
        return merge(local, sync)
    }

    private suspend fun persistConversations(uid: String, snap: QuerySnapshot) {
        fun partnerOf(participants: Any?): String? =
            (participants as? List<*>)?.filterIsInstance<String>()?.firstOrNull { it != uid }

        runCatching { userRepository.getUsers(snap.documents.mapNotNull { partnerOf(it.get("participants")) }) }
        val rows = snap.documents.mapNotNull { d ->
            val partner = partnerOf(d.get("participants")) ?: return@mapNotNull null
            val unread = ((d.get("unread") as? Map<*, *>)?.get(uid) as? Number)?.toInt() ?: 0
            ConversationEntity(d.id, partner, d.getString("lastMessage").orEmpty(), d.millis("lastMessageAt"), unread)
        }
        conversationDao.upsert(rows)
    }

    /** ChatController@show/poll - live message stream (latest 200). */
    override fun observeMessages(partnerId: String): Flow<List<Message>> {
        val uid = me ?: return flowOf(emptyList())
        val chatId = chatIdOf(uid, partnerId)

        val sync = db.collection(Col.CHATS).document(chatId).collection(Col.MESSAGES)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(Limits.MESSAGES_LIMIT.toLong())
            .snapshotFlow()
            .onEach { snap -> messageDao.upsert(snap.documents.map { it.toMessage(chatId).toEntity() }) }
            .catch { }
            .filter { false }
            .map { emptyList<Message>() }

        val local = messageDao.observe(chatId).map { rows -> rows.map { it.toDomain() } }
        return merge(local, sync)
    }

    /** ChatController@send (max 2000 chars). Offline-first: the write is queued by the SDK. */
    override suspend fun sendMessage(partnerId: String, body: String) {
        val text = body.trim().take(2000)
        if (text.isEmpty()) return
        firebaseCall {
            val uid = me ?: throw AppError.Forbidden
            if (uid == partnerId) throw AppError.Forbidden           // abort_if(self, 422)
            val chatRef = db.collection(Col.CHATS).document(chatIdOf(uid, partnerId))
            val msgRef = chatRef.collection(Col.MESSAGES).document()

            val batch = db.batch()
            batch.set(
                chatRef,
                mapOf(
                    "participants" to listOf(uid, partnerId).sorted(),
                    "lastMessage" to text,
                    "lastMessageAt" to FieldValue.serverTimestamp(),
                    "unread" to mapOf(partnerId to FieldValue.increment(1)),
                ),
                SetOptions.merge(),
            )
            batch.set(
                msgRef,
                mapOf(
                    "senderId" to uid,
                    "receiverId" to partnerId,
                    "body" to text,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "readAt" to null,
                ),
            )
            batch.commit() // intentionally not awaited (would block while offline)
            Unit
        }
    }

    /** Message::...->whereNull('read_at')->update(['read_at' => now()]) */
    override suspend fun markRead(partnerId: String) {
        val uid = me ?: return
        firebaseCall {
            val chatRef = db.collection(Col.CHATS).document(chatIdOf(uid, partnerId))
            val unread = chatRef.collection(Col.MESSAGES)
                .whereEqualTo("receiverId", uid)
                .whereEqualTo("readAt", null)
                .get().await().documents.take(450)
            if (unread.isNotEmpty()) {
                val batch = db.batch()
                unread.forEach { batch.update(it.reference, "readAt", FieldValue.serverTimestamp()) }
                batch.update(chatRef, "unread.$uid", 0)
                batch.commit()
            }
            Unit
        }
    }
}
