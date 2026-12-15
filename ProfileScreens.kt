package com.mytok.app.ui.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.mytok.app.R
import com.mytok.app.core.Cursor
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.*
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

// ====================================================================== profile

data class ProfileUiState(
    val loading: Boolean = true,
    val profile: UserProfile? = null,
    val videos: List<Video> = emptyList(),
    val videosLoading: Boolean = false,
    val endReached: Boolean = false,
    val error: Throwable? = null,
)

@HiltViewModel
class ProfileViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val userRepository: UserRepository,
    private val videoRepository: VideoRepository,
    private val followRepository: FollowRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val userId: String = checkNotNull(savedStateHandle["userId"])
    private val _state = MutableStateFlow(ProfileUiState())
    val state = _state.asStateFlow()
    val statusRes: StateFlow<Int?> = MutableStateFlow(savedStateHandle.get<Int>("status")?.takeIf { it != 0 })
    private val _events = kotlinx.coroutines.channels.Channel<UiEvent>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var viewer: User? = null
    private var cursor: Cursor? = null

    init {
        viewModelScope.launch {
            authRepository.session.filter { it !is SessionState.Loading }
                .map { (it as? SessionState.SignedIn)?.user }
                .distinctUntilChangedBy { it?.id }
                .collect { viewer = it; reload() }
        }
    }

    private suspend fun reload() {
        cursor = null
        _state.update { ProfileUiState(loading = true) }
        try {
            val p = userRepository.getProfile(userId, viewer)
            _state.update { it.copy(loading = false, profile = p) }
            loadMore()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e) }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.videosLoading || s.endReached || s.profile == null) return
        _state.update { it.copy(videosLoading = true) }
        viewModelScope.launch {
            try {
                val sees = viewer != null && (viewer!!.id == userId || viewer!!.isAdmin)
                val page = videoRepository.getUserVideos(userId, sees, cursor)
                cursor = page.nextCursor
                _state.update { it.copy(videos = it.videos + page.items, videosLoading = false, endReached = page.nextCursor == null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(videosLoading = false, endReached = true) }
            }
        }
    }

    fun toggleFollow() {
        val me = viewer ?: return run { _events.trySend(UiEvent.RequireLogin); Unit }
        viewModelScope.launch {
            try {
                val r = followRepository.toggleFollow(me, userId)
                _state.update { s -> s.copy(profile = s.profile?.copy(isFollowing = r.following, followers = r.followers)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(UiEvent.Error(e))
            }
        }
    }
}

/** resources/views/profile/show.blade.php */
@Composable
fun ProfileScreen(
    myId: String?, onOpenVideo: (String) -> Unit, onEdit: () -> Unit, onMessage: (String) -> Unit,
    onRequireLogin: () -> Unit, onLogout: () -> Unit, viewModel: ProfileViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val status by viewModel.statusRes.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.events.collect { if (it is UiEvent.RequireLogin) onRequireLogin() } }

    val profile = state.profile
    when {
        state.loading -> CenterLoading()
        profile == null -> CenterMessage(stringResource((state.error ?: com.mytok.app.core.AppError.NotFound).messageRes()))
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(3), modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    status?.let { StatusBanner(stringResource(it)) }
                    ProfileHeader(profile, myId, onEdit, onMessage, viewModel::toggleFollow, onRequireLogin, onLogout)
                }
            }
            if (state.videos.isEmpty() && !state.videosLoading) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        stringResource(R.string.empty_foryou), color = C.Zinc500,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            items(state.videos, key = { it.id }) { v -> VideoTile(v) { onOpenVideo(v.id) } }
            if (!state.endReached) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LaunchedEffect(state.videos.size) { viewModel.loadMore() }
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = C.Pink600)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileHeader(
    p: UserProfile, myId: String?, onEdit: () -> Unit, onMessage: (String) -> Unit,
    onFollow: () -> Unit, onRequireLogin: () -> Unit, onLogout: () -> Unit,
) {
    Column(Modifier.padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Avatar(p.user.avatarUrl, 96.dp)
            Column(Modifier.weight(1f)) {
                Text(p.user.username, color = C.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(p.user.name, color = C.Zinc400)
                Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        myId == p.user.id -> {
                            ZincButton(stringResource(R.string.edit_profile_btn), onEdit)
                            ZincButton(stringResource(R.string.logout), onLogout)
                        }
                        myId != null -> {
                            if (p.isFollowing) ZincButton(stringResource(R.string.following), onFollow)
                            else PinkButton(stringResource(R.string.follow), onFollow)
                            ZincButton(stringResource(R.string.message), { onMessage(p.user.id) })
                        }
                        else -> PinkButton(stringResource(R.string.follow), onRequireLogin)
                    }
                }
            }
        }
        Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Stat(p.following, R.string.following); Stat(p.followers, R.string.followers); Stat(p.likes, R.string.likes)
        }
        if (!p.user.bio.isNullOrBlank()) Text(p.user.bio, color = C.White, modifier = Modifier.padding(top = 12.dp))
        HorizontalDivider(Modifier.padding(top = 24.dp), color = C.Zinc800)
    }
}

@Composable
private fun Stat(value: Long, label: Int) {
    Row {
        Text(value.toString(), color = C.White, fontWeight = FontWeight.Bold)
        Text(" " + stringResource(label), color = C.Zinc400)
    }
}

@Composable
private fun VideoTile(v: Video, onClick: () -> Unit) {
    Box(Modifier.aspectRatio(3f / 4f).background(C.Zinc900).clickable(onClick = onClick)) {
        VideoThumb(v.videoUrl, Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))).padding(8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("▶ ${v.views}", color = C.White, fontSize = 12.sp)
            Text("♥ ${v.likesCount}", color = C.White, fontSize = 12.sp)
        }
        if (!v.isActive) {
            Text(
                stringResource(R.string.hidden_badge), color = C.Yellow400, fontSize = 12.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp).clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 4.dp),
            )
        }
    }
}

// ====================================================================== edit profile

data class EditProfileState(val saving: Boolean = false, val error: Throwable? = null, val saved: Boolean = false)

@HiltViewModel
class EditProfileViewModel @Inject constructor(
    private val userRepository: UserRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(EditProfileState())
    val state = _state.asStateFlow()
    val session = authRepository.session

    fun save(name: String, username: String, bio: String, avatar: Uri?) {
        val me = (authRepository.session.value as? SessionState.SignedIn)?.user ?: return
        if (_state.value.saving) return
        _state.update { EditProfileState(saving = true) }
        viewModelScope.launch {
            try {
                userRepository.updateProfile(me, name, username, bio, avatar)
                _state.update { EditProfileState(saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { EditProfileState(error = e) }
            }
        }
    }
}

/** resources/views/profile/edit.blade.php */
@Composable
fun EditProfileScreen(onSaved: () -> Unit, viewModel: EditProfileViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val user = (session as? SessionState.SignedIn)?.user ?: return CenterLoading()

    var name by remember(user.id) { mutableStateOf(user.name) }
    var username by remember(user.id) { mutableStateOf(user.username) }
    var bio by remember(user.id) { mutableStateOf(user.bio.orEmpty()) }
    var avatar by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { avatar = it }

    LaunchedEffect(state.saved) { if (state.saved) onSaved() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(stringResource(R.string.edit_profile_title), color = C.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        state.error?.let { ErrorBanner(stringResource(it.messageRes())) }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (avatar != null) {
                AsyncImage(avatar, null, Modifier.size(80.dp).clip(androidx.compose.foundation.shape.CircleShape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            } else Avatar(user.avatarUrl, 80.dp)
            ZincButton(stringResource(R.string.choose_image), {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            })
        }
        DarkField(name, { name = it }, label = stringResource(R.string.name_label), maxLength = 60)
        DarkField(username, { username = it }, label = stringResource(R.string.username_label), maxLength = 24)
        DarkField(bio, { bio = it }, label = stringResource(R.string.bio_label), minLines = 3, maxLength = 255)
        PinkButton(stringResource(R.string.save), { viewModel.save(name, username, bio, avatar) }, Modifier.fillMaxWidth(), enabled = !state.saving)
    }
}
