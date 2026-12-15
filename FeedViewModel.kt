package com.mytok.app.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mytok.app.core.Cursor
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.*
import com.mytok.app.ui.common.UiEvent
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FeedUiState(
    val tab: FeedTab = FeedTab.FOR_YOU,
    val items: List<FeedItem> = emptyList(),
    val loading: Boolean = true,
    val endReached: Boolean = false,
    val error: Throwable? = null,
    val followingIds: Set<String> = emptySet(),
    val commentsFor: String? = null,
    val comments: List<Comment> = emptyList(),
    val commentsLoading: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FeedViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val interactionRepository: InteractionRepository,
    private val followRepository: FollowRepository,
    private val adRepository: AdRepository,
    private val videoRepository: VideoRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(FeedUiState())
    val state = _state.asStateFlow()
    val session = authRepository.session

    private val _events = Channel<UiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var viewer: User? = null
    private var cursor: Cursor? = null
    private var loadJob: Job? = null
    private val counted = mutableSetOf<String>()   // `const counted = new Set()` in the web script

    init {
        // Reload when the user logs in / out (liked state + the Following tab depend on it).
        viewModelScope.launch {
            authRepository.session
                .filter { it !is SessionState.Loading }
                .map { (it as? SessionState.SignedIn)?.user }
                .distinctUntilChangedBy { it?.id }
                .collect { user ->
                    viewer = user
                    if (user == null) _state.update { it.copy(tab = FeedTab.FOR_YOU) }
                    load(reset = true)
                }
        }
        // Realtime "who do I follow" -> hides the + badge, drives the Following tab.
        viewModelScope.launch {
            authRepository.session
                .map { (it as? SessionState.SignedIn)?.user?.id }
                .distinctUntilChanged()
                .flatMapLatest { id -> if (id == null) flowOf(emptySet()) else followRepository.observeFollowingIds() }
                .collect { ids -> _state.update { it.copy(followingIds = ids) } }
        }
    }

    // ---------------------------------------------------------------- paging
    fun selectTab(tab: FeedTab) {
        if (tab == _state.value.tab) return
        _state.update { it.copy(tab = tab) }
        load(reset = true)
    }

    fun loadMore() = load(reset = false)
    fun retry() = load(reset = true)

    private fun load(reset: Boolean) {
        if (reset) {
            loadJob?.cancel()
            cursor = null
            _state.update { it.copy(items = emptyList(), endReached = false, error = null, loading = false) }
        } else if (_state.value.loading || _state.value.endReached) return

        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            try {
                val page = feedRepository.loadFeed(_state.value.tab, cursor, viewer)
                cursor = page.nextCursor
                _state.update {
                    it.copy(items = it.items + page.items, loading = false, endReached = page.nextCursor == null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e) }
            }
        }
    }

    // ---------------------------------------------------------------- view / impression counting
    fun onShown(item: FeedItem) {
        if (!counted.add(item.key)) return
        viewModelScope.launch {
            when (item) {
                is FeedItem.VideoItem -> videoRepository.recordView(item.video.id)
                is FeedItem.AdItem -> adRepository.trackImpression(item.ad.id)
            }
        }
    }

    fun onAdClick(ad: Ad) {
        viewModelScope.launch { adRepository.trackClick(ad.id) }
    }

    // ---------------------------------------------------------------- like
    fun toggleLike(video: Video) {
        val me = viewer ?: return requireLogin()
        val optimistic = !video.likedByMe
        patchVideo(video.id) { it.copy(likedByMe = optimistic, likesCount = (it.likesCount + if (optimistic) 1 else -1).coerceAtLeast(0)) }
        viewModelScope.launch {
            try {
                val r = interactionRepository.toggleLike(video.id, me)
                patchVideo(video.id) { it.copy(likedByMe = r.liked, likesCount = r.count) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                patchVideo(video.id) { video }       // roll back
                _events.send(UiEvent.Error(e))
            }
        }
    }

    private fun patchVideo(id: String, transform: (Video) -> Video) {
        _state.update { s ->
            s.copy(items = s.items.map { item ->
                if (item is FeedItem.VideoItem && item.video.id == id) item.copy(video = transform(item.video)) else item
            })
        }
    }

    // ---------------------------------------------------------------- follow
    fun toggleFollow(userId: String) {
        val me = viewer ?: return requireLogin()
        viewModelScope.launch {
            try { followRepository.toggleFollow(me, userId) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _events.send(UiEvent.Error(e))
            }
        }
    }

    // ---------------------------------------------------------------- comments
    fun openComments(videoId: String) {
        _state.update { it.copy(commentsFor = videoId, comments = emptyList(), commentsLoading = true) }
        viewModelScope.launch {
            try {
                val list = interactionRepository.getComments(videoId)
                _state.update { if (it.commentsFor == videoId) it.copy(comments = list, commentsLoading = false) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(commentsLoading = false) }
                _events.send(UiEvent.Error(e))
            }
        }
    }

    fun closeComments() = _state.update { it.copy(commentsFor = null, comments = emptyList()) }

    fun postComment(text: String) {
        val me = viewer ?: return requireLogin()
        val videoId = _state.value.commentsFor ?: return
        if (text.isBlank()) return
        viewModelScope.launch {
            try {
                val r = interactionRepository.addComment(videoId, me, text)
                _state.update { it.copy(comments = listOf(r.comment) + it.comments) }
                patchVideo(videoId) { it.copy(commentsCount = r.count) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(UiEvent.Error(e))
            }
        }
    }

    fun deleteComment(comment: Comment) {
        val videoId = _state.value.commentsFor ?: return
        viewModelScope.launch {
            try {
                interactionRepository.deleteComment(videoId, comment.id)
                _state.update { it.copy(comments = it.comments.filterNot { c -> c.id == comment.id }) }
                patchVideo(videoId) { it.copy(commentsCount = (it.commentsCount - 1).coerceAtLeast(0)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.send(UiEvent.Error(e))
            }
        }
    }

    private fun requireLogin() {
        _events.trySend(UiEvent.RequireLogin)
    }
}
