package com.mytok.app.di

import android.content.Context
import androidx.room.Room
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.mytok.app.data.local.*
import com.mytok.app.data.repository.*
import com.mytok.app.domain.repository.*
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton fun firebaseAuth(): FirebaseAuth = FirebaseAuth.getInstance()
    @Provides @Singleton fun firestore(): FirebaseFirestore = FirebaseFirestore.getInstance() // offline persistence is on by default
    @Provides @Singleton fun storage(): FirebaseStorage = FirebaseStorage.getInstance()

    @Provides @Singleton @ApplicationScope
    fun appScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Provides @Singleton
    fun database(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "mytok.db")
            .fallbackToDestructiveMigration() // it's a cache: rebuilding from Firestore is always safe
            .build()

    @Provides fun userDao(db: AppDatabase): UserDao = db.userDao()
    @Provides fun videoDao(db: AppDatabase): VideoDao = db.videoDao()
    @Provides fun followDao(db: AppDatabase): FollowDao = db.followDao()
    @Provides fun conversationDao(db: AppDatabase): ConversationDao = db.conversationDao()
    @Provides fun messageDao(db: AppDatabase): MessageDao = db.messageDao()
    @Provides fun uploadDao(db: AppDatabase): UploadDao = db.uploadDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds @Singleton abstract fun auth(impl: AuthRepositoryImpl): AuthRepository
    @Binds @Singleton abstract fun users(impl: UserRepositoryImpl): UserRepository
    @Binds @Singleton abstract fun feed(impl: FeedRepositoryImpl): FeedRepository
    @Binds @Singleton abstract fun videos(impl: VideoRepositoryImpl): VideoRepository
    @Binds @Singleton abstract fun interactions(impl: InteractionRepositoryImpl): InteractionRepository
    @Binds @Singleton abstract fun follows(impl: FollowRepositoryImpl): FollowRepository
    @Binds @Singleton abstract fun chat(impl: ChatRepositoryImpl): ChatRepository
    @Binds @Singleton abstract fun ads(impl: AdRepositoryImpl): AdRepository
    @Binds @Singleton abstract fun admin(impl: AdminRepositoryImpl): AdminRepository
    @Binds @Singleton abstract fun uploads(impl: UploadRepositoryImpl): UploadRepository
}
