package com.mytok.app.ui.upload

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.mytok.app.R
import com.mytok.app.core.AppError
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.AuthRepository
import com.mytok.app.domain.repository.UploadRepository
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class UploadUiState(val submitting: Boolean = false, val error: Throwable? = null)

@HiltViewModel
class UploadViewModel @Inject constructor(
    private val uploadRepository: UploadRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(UploadUiState())
    val state = _state.asStateFlow()
    val uploads: StateFlow<List<PendingUpload>> =
        uploadRepository.observeUploads().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val currentId = MutableStateFlow<String?>(null)
    private val _uploaded = Channel<String>(Channel.BUFFERED)
    val uploaded = _uploaded.receiveAsFlow()

    init {
        // redirect()->route('videos.show') once *our* upload finishes
        viewModelScope.launch {
            combine(uploads, currentId) { list, id -> list.firstOrNull { it.id == id && it.status == UploadStatus.DONE } }
                .filterNotNull()
                .collect { _uploaded.send(it.id); uploadRepository.dismiss(it.id); currentId.value = null }
        }
    }

    fun submit(video: Uri?, caption: String) {
        val me = (authRepository.session.value as? SessionState.SignedIn)?.user ?: return
        if (video == null) { _state.update { UploadUiState(error = AppError.VideoRequired) }; return }
        _state.update { UploadUiState(submitting = true) }
        viewModelScope.launch {
            try {
                currentId.value = uploadRepository.enqueue(me, video, caption)
                _state.update { UploadUiState() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { UploadUiState(error = e) }
            }
        }
    }

    fun retry(id: String) = viewModelScope.launch { currentId.value = id; uploadRepository.retry(id) }
    fun dismiss(id: String) = viewModelScope.launch { uploadRepository.dismiss(id) }
}

/** resources/views/videos/create.blade.php (+ upload progress, which a browser form gave you for free). */
@Composable
fun UploadScreen(onUploaded: (videoId: String) -> Unit, viewModel: UploadViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val uploads by viewModel.uploads.collectAsStateWithLifecycle()
    var video by remember { mutableStateOf<Uri?>(null) }
    var caption by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) video = it }

    LaunchedEffect(Unit) { viewModel.uploaded.collect { onUploaded(it) } }
    val busy = uploads.any { it.status == UploadStatus.QUEUED || it.status == UploadStatus.UPLOADING }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.upload_title), color = C.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        state.error?.let { ErrorBanner(stringResource(it.messageRes())) }

        Column {
            Text(stringResource(R.string.upload_file_label), color = C.Zinc400, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
            PinkButton(stringResource(R.string.choose_video), {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            })
            video?.let { uri ->
                val context = LocalContext.current
                val exo = remember(uri) { ExoPlayer.Builder(context).build().apply { setMediaItem(MediaItem.fromUri(uri)); prepare() } }
                DisposableEffect(exo) { onDispose { exo.release() } }
                AndroidView(
                    factory = { ctx -> PlayerView(ctx).apply { useController = true; setPlayer(exo) } },
                    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().height(384.dp).clip(RoundedCornerShape(8.dp)).background(C.Zinc900),
                )
            }
        }

        DarkField(caption, { caption = it }, label = stringResource(R.string.caption_label),
            hint = stringResource(R.string.caption_hint), minLines = 3, maxLength = 500)

        PinkButton(stringResource(R.string.post), { viewModel.submit(video, caption); video = null; caption = "" },
            Modifier.fillMaxWidth(), enabled = !state.submitting && !busy)

        uploads.forEach { UploadRow(it, { viewModel.retry(it.id) }, { viewModel.dismiss(it.id) }) }
    }
}

@Composable
private fun UploadRow(u: PendingUpload, onRetry: () -> Unit, onDismiss: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.Zinc900).padding(12.dp)) {
        when (u.status) {
            UploadStatus.QUEUED, UploadStatus.UPLOADING -> {
                Text("${stringResource(R.string.uploading)} ${u.progress}%", color = C.White, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { u.progress / 100f }, modifier = Modifier.fillMaxWidth(), color = C.Pink600, trackColor = C.Zinc800)
            }
            UploadStatus.FAILED -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.upload_failed), color = C.Red300, modifier = Modifier.weight(1f))
                ZincButton(stringResource(R.string.retry), onRetry); ZincButton("✕", onDismiss)
            }
            UploadStatus.DONE -> Text(stringResource(R.string.uploaded_ok), color = C.Green300)
        }
    }
}
