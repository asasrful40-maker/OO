package com.mytok.app.ui.video

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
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
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.mytok.app.R
import com.mytok.app.domain.model.SessionState
import com.mytok.app.domain.model.VideoDetail
import com.mytok.app.domain.repository.AuthRepository
import com.mytok.app.domain.repository.InteractionRepository
import com.mytok.app.domain.repository.VideoRepository
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class VideoDetailState(
    val loading: Boolean = true,
    val detail: VideoDetail? = null,
    val error: Throwable? = null,
    val deleted: Boolean = false,
)

@HiltViewModel
class VideoDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val videoRepository: VideoRepository,
    private val interactionRepository: InteractionRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val videoId: String = checkNotNull(savedStateHandle["videoId"])
    private val _state = MutableStateFlow(VideoDetailState())
    val state = _state.asStateFlow()
    val statusRes: StateFlow<Int?> = MutableStateFlow(savedStateHandle.get<Int>("status")?.takeIf { it != 0 })

    private val viewer get() = (authRepository.session.value as? SessionState.SignedIn)?.user

    init {
        viewModelScope.launch {
            authRepository.session.filter { it !is SessionState.Loading }.first()
            try {
                val d = videoRepository.getVideo(videoId, viewer)
                _state.update { VideoDetailState(loading = false, detail = d) }
                videoRepository.recordView(videoId)                       // post('/videos/{id}/view')
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { VideoDetailState(loading = false, error = e) }
            }
        }
    }

    fun toggleLike(onLogin: () -> Unit) {
        val me = viewer ?: return onLogin()
        val d = _state.value.detail ?: return
        viewModelScope.launch {
            try {
                val r = interactionRepository.toggleLike(videoId, me)
                _state.update { it.copy(detail = d.copy(video = d.video.copy(likedByMe = r.liked, likesCount = r.count))) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { }
        }
    }

    fun delete() {
        val d = _state.value.detail ?: return
        viewModelScope.launch {
            try {
                videoRepository.deleteVideo(d.video)
                _state.update { it.copy(deleted = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e) }
            }
        }
    }
}

/** resources/views/videos/show.blade.php */
@Composable
fun VideoDetailScreen(
    onOpenProfile: (String) -> Unit, onRequireLogin: () -> Unit, onDeleted: (userId: String) -> Unit,
    viewModel: VideoDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.statusRes.collectAsStateWithLifecycle()
    val session by hiltViewModel<com.mytok.app.ui.login.SessionViewModel>().session.collectAsStateWithLifecycle()
    val me = (session as? SessionState.SignedIn)?.user
    var confirmDelete by remember { mutableStateOf(false) }

    val detail = state.detail
    LaunchedEffect(state.deleted) { if (state.deleted && detail != null) onDeleted(detail.author.id) }

    when {
        state.loading -> CenterLoading()
        detail == null -> CenterMessage(stringResource((state.error ?: com.mytok.app.core.AppError.NotFound).messageRes()))
        else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            status?.let { StatusBanner(stringResource(it)) }
            val v = detail.video
            val context = LocalContext.current
            val exo = remember {
                ExoPlayer.Builder(context).build().apply {
                    repeatMode = Player.REPEAT_MODE_ONE
                    setMediaItem(MediaItem.fromUri(v.videoUrl)); prepare(); playWhenReady = true
                }
            }
            DisposableEffect(Unit) { onDispose { exo.release() } }

            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply { useController = true; setPlayer(exo) } },
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).aspectRatio(9f / 16f, matchHeightConstraintsFirst = true)
                    .padding(16.dp).clip(RoundedCornerShape(12.dp)).background(C.Zinc950),
            )

            Column(Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(detail.author.avatarUrl, 48.dp)
                    Column {
                        Text(
                            "@" + detail.author.username, color = C.White, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { onOpenProfile(detail.author.id) },
                        )
                        Text(humanDiff(v.createdAt), color = C.Zinc500, fontSize = 12.sp)
                    }
                }
                if (!v.caption.isNullOrBlank()) Text(v.caption, color = C.White, modifier = Modifier.padding(top = 16.dp))

                Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Text(
                        "♥ ${v.likesCount}", fontSize = 18.sp, color = if (v.likedByMe) C.Red500 else C.Zinc300,
                        modifier = Modifier.clickable { viewModel.toggleLike(onRequireLogin) },
                    )
                    Text("💬 ${v.commentsCount}", color = C.Zinc300)
                    Text("👁 ${v.views}", color = C.Zinc300)
                }

                if (me?.id == v.userId) {
                    Spacer(Modifier.height(24.dp))
                    Text(
                        stringResource(R.string.delete_video), color = C.Red400, fontSize = 14.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(C.Red600.copy(alpha = 0.2f))
                            .clickable { confirmDelete = true }.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_video_confirm)) },
            confirmButton = { TextButton({ confirmDelete = false; viewModel.delete() }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
