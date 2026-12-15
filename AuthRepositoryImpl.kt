package com.mytok.app.data.repository

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.mytok.app.BuildConfig
import com.mytok.app.core.AppError
import com.mytok.app.data.local.AppDatabase
import com.mytok.app.data.local.UserDao
import com.mytok.app.data.local.toEntity
import com.mytok.app.data.remote.*
import com.mytok.app.di.ApplicationScope
import com.mytok.app.domain.model.SessionState
import com.mytok.app.domain.repository.AuthRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.text.Normalizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * Auth\GoogleController + NotBanned middleware.
 *
 * [session] is the single source of truth for "who is logged in". It follows the Firebase Auth user and
 * the live users/{uid} document, so a ban applied by an admin logs the user out immediately - which is
 * what the NotBanned middleware did on the next request.
 */
@Singleton
class AuthRepositoryImpl @Inject constructor(
    private val auth: FirebaseAuth,
    private val db: FirebaseFirestore,
    private val userDao: UserDao,
    private val appDb: AppDatabase,
    @ApplicationScope scope: CoroutineScope,
) : AuthRepository {

    private val bannedFlag = MutableStateFlow(false)

    private fun firebaseUser(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val session: StateFlow<SessionState> = firebaseUser()
        .flatMapLatest { fu ->
            if (fu == null) {
                bannedFlag.map<Boolean, SessionState> { SessionState.SignedOut(it) }
            } else {
                db.collection(Col.USERS).document(fu.uid).snapshotFlow()
                    .map<DocumentSnapshot, SessionState> { snap ->
                        when {
                            !snap.exists() -> SessionState.Loading          // profile is being created
                            snap.toUser().isBanned -> SessionState.SignedOut(banned = true)
                            else -> SessionState.SignedIn(snap.toUser())
                        }
                    }
                    .catch { emit(SessionState.Loading) }
            }
        }
        .onEach { state ->
            if (state is SessionState.SignedIn) {
                userDao.upsert(listOf(state.user.toEntity()))
            } else if (state is SessionState.SignedOut && state.banned && auth.currentUser != null) {
                bannedFlag.value = true
                auth.signOut()
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, SessionState.Loading)

    override suspend fun signInWithGoogle(idToken: String) = firebaseCall {
        bannedFlag.value = false
        val result = auth.signInWithCredential(GoogleAuthProvider.getCredential(idToken, null)).await()
        val firebaseUser = result.user ?: throw AppError.Unknown(null)
        try {
            ensureProfile(firebaseUser)
        } catch (e: Exception) {
            auth.signOut()
            throw e
        }
    }

    override suspend fun signOut() {
        bannedFlag.value = false
        auth.signOut()
        // wipe viewer-specific cache (likedByMe, follows, chats, ...)
        withContext(Dispatchers.IO) { appDb.clearAllTables() }
    }

    // ------------------------------------------------------------------------------------------

    /** The "User::create / update + ADMIN_EMAIL promotion" part of GoogleController@callback. */
    private suspend fun ensureProfile(fu: FirebaseUser) {
        val userRef = db.collection(Col.USERS).document(fu.uid)
        val snap = userRef.get().await()
        val email = fu.email.orEmpty()
        val photo = fu.photoUrl?.toString()

        if (!snap.exists()) {
            val name = (fu.displayName?.takeIf { it.isNotBlank() } ?: "User").take(60)
            createProfile(fu.uid, name, email, photo)
        } else if (snap.getString("avatar").isNullOrBlank() && photo != null) {
            userRef.update("avatar", photo).await()
        }

        // .env ADMIN_EMAIL -> is_admin = true. The security rules only accept this for the configured email.
        val adminEmail = BuildConfig.ADMIN_EMAIL
        if (adminEmail.isNotBlank() && email.equals(adminEmail, ignoreCase = true) &&
            snap.getBoolean("isAdmin") != true
        ) {
            try { userRef.update("isAdmin", true).await() } catch (e: Exception) { /* rules decide */ }
        }
    }

    /** uniqueUsername() + User::create(), atomically, so two people can never get the same username. */
    private suspend fun createProfile(uid: String, name: String, email: String, photo: String?) {
        val base = slugUsername(name)
        val userRef = db.collection(Col.USERS).document(uid)
        val privateRef = db.collection(Col.USER_PRIVATE).document(uid)

        db.runTransaction { tx ->
            var candidate = base
            while (tx.get(db.collection(Col.USERNAMES).document(candidate.lowercase())).exists()) {
                candidate = base + Random.nextInt(100, 99999)
            }
            tx.set(db.collection(Col.USERNAMES).document(candidate.lowercase()), mapOf("uid" to uid))
            tx.set(
                userRef,
                mapOf(
                    "name" to name,
                    "nameLower" to name.lowercase(),
                    "username" to candidate,
                    "usernameLower" to candidate.lowercase(),
                    "avatar" to photo,
                    "avatarPath" to null,
                    "bio" to null,
                    "isAdmin" to false,
                    "isBanned" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            tx.set(
                privateRef,
                mapOf(
                    "email" to email,
                    "emailLower" to email.lowercase(),
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            candidate
        }.await()
    }

    /** Str::slug($name, '_') limited to 15 chars, falling back to "user". */
    private fun slugUsername(name: String): String {
        val ascii = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val slug = ascii.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(15)
        return slug.ifBlank { "user" }
    }
}
