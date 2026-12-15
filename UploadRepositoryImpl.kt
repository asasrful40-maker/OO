package com.mytok.app.data.repository

import android.content.Context
import android.net.Uri
import androidx.work.*
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageMetadata
import com.mytok.app.core.AppError
import com.mytok.app.core.Limits
import com.mytok.app.data.local.PendingUploadEntity
import com.mytok.app.data.local.UploadDao
import com.mytok.app.data.local.toDomain
import com.mytok.app.data.remote.*
import com.mytok.app.domain.model.PendingUpload
import com.mytok.app.domain.model.UploadStatus
import com.mytok.app.domain.model.User
import com.mytok.app.domain.repository.UploadRepository
import com.mytok.app.worker.UploadWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * VideoController@store, rebuilt for mobile: a 100 MB upload must survive screen-off and app switches.
 * Flow: validate -> copy to app storage -> Room row (QUEUED) -> WorkManager job -> Storage upload ->
 * Firestore video doc. The Room row drives the progress UI.
 */
@Singleton
class UploadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: FirebaseFirestore,
    private val storage: FirebaseStorage,
    private val uploadDao: UploadDao,
) : UploadRepository {

    override fun observeUploads(): Flow<List<PendingUpload>> =
        uploadDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override suspend fun enqueue(viewer: User, video: Uri, caption: String?): String = firebaseCall {
        val info = context.mediaInfo(video)
        if (info.mimeType !in Limits.VIDEO_MIME) throw AppError.VideoType          // video.mimetypes
        if (info.sizeBytes > Limits.MAX_VIDEO_BYTES) throw AppError.VideoSize      // video.max

        val id = db.collection(Col.VIDEOS).document().id
        val file = withContext(Dispatchers.IO) {
            val dir = File(context.filesDir, "uploads").apply { mkdirs() }
            File(dir, "$id.${extensionFor(info.mimeType)}").also { out ->
                val input = context.contentResolver.openInputStream(video) ?: throw IOException("cannot open $video")
                input.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
        }
        uploadDao.upsert(
            PendingUploadEntity(
                id = id, ownerId = viewer.id, localPath = file.absolutePath, mimeType = info.mimeType,
                caption = caption?.trim()?.take(500)?.ifBlank { null },
                status = UploadStatus.QUEUED.name, progress = 0, error = null,
                createdAt = System.currentTimeMillis(),
            ),
        )
        schedule(id)
        id
    }

    override suspend fun retry(id: String) {
        uploadDao.update(id, UploadStatus.QUEUED.name, 0, null)
        schedule(id)
    }

    override suspend fun dismiss(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork("upload-$id")
        uploadDao.get(id)?.let { File(it.localPath).delete() }
        uploadDao.delete(id)
    }

    private fun schedule(id: String) {
        val request = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_ID to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("upload-$id", ExistingWorkPolicy.REPLACE, request)
    }

    override suspend fun runUpload(id: String): Boolean {
        val row = uploadDao.get(id) ?: return false
        val file = File(row.localPath)
        if (!file.exists()) {
            uploadDao.update(id, UploadStatus.FAILED.name, 0, "file missing")
            return false
        }
        uploadDao.update(id, UploadStatus.UPLOADING.name, row.progress, null)
        return try {
            val path = "videos/${row.ownerId}/$id.${file.extension}"
            val ref = storage.reference.child(path)

            coroutineScope {
                var last = -1
                val task = ref.putFile(
                    Uri.fromFile(file),
                    StorageMetadata.Builder().setContentType(row.mimeType).build(),
                )
                task.addOnProgressListener { s ->
                    val pct = if (s.totalByteCount > 0) (100 * s.bytesTransferred / s.totalByteCount).toInt() else 0
                    if (pct != last) {
                        last = pct
                        launch { uploadDao.updateProgress(id, pct) }
                    }
                }
                task.await()
            }

            val url = ref.downloadUrl.await().toString()
            db.collection(Col.VIDEOS).document(id).set(
                mapOf(
                    "userId" to row.ownerId,
                    "caption" to row.caption,
                    "videoUrl" to url,
                    "storagePath" to path,
                    "views" to 0L,
                    "likesCount" to 0L,
                    "commentsCount" to 0L,
                    "isActive" to true,
                    "ownerBanned" to false,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            ).await()

            uploadDao.update(id, UploadStatus.DONE.name, 100, null)
            file.delete()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            uploadDao.update(id, UploadStatus.FAILED.name, row.progress, e.message)
            false
        }
    }
}
