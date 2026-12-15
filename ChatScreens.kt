package com.mytok.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mytok.app.R
import com.mytok.app.core.AppError
import com.mytok.app.domain.model.*
import com.mytok.app.domain.repository.*
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

// ====================================================================== conversation list

@HiltViewModel
class ChatListViewModel @Inject constructor(
    chatRepository: ChatRepository,
    private val followRepository: FollowRepository,
) : ViewModel() {
    val conversations: StateFlow<List<Conversation>> =
        chatRepository.observeConversations().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _following = MutableStateFlow<List<User>>(emptyList())
    val following = _following.asStateFlow()

    init {
        viewModelScope.launch {
            try { _following.value = followRepository.getFollowingUsers() } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }
}

/** resources/views/chat/index.blade.php */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatListScreen(onOpenChat: (String) -> Unit, viewModel: ChatListViewModel = hiltViewModel()) {
    val partners by viewModel.conversations.collectAsStateWithLifecycle()
    val following by viewModel.following.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Text(stringResource(R.string.chat_title), color = C.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(24.dp))

        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, C.Zinc800, RoundedCornerShape(12.dp))) {
            if (partners.isEmpty()) {
                Text(stringResource(R.string.no_convos), color = C.Zinc500, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))
            }
            partners.forEachIndexed { i, c ->
                if (i > 0) HorizontalDivider(color = C.Zinc800)
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenChat(c.partner.id) }.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Avatar(c.partner.avatarUrl, 48.dp)
                    Column(Modifier.weight(1f)) {
                        Text(c.partner.name, color = C.White, fontWeight = FontWeight.SemiBold)
                        Text(c.lastMessage, color = C.Zinc400, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (c.unread > 0) {
                        Text(
                            c.unread.toString(), color = C.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(CircleShape).background(C.Pink600).padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }

        if (following.isNotEmpty()) {
            Text(
                stringResource(R.string.new_chat).uppercase(), color = C.Zinc500, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 32.dp, bottom = 12.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                following.forEach { f ->
                    Row(
                        Modifier.clip(CircleShape).background(C.Zinc900).clickable { onOpenChat(f.id) }.padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Avatar(f.avatarUrl, 32.dp)
                        Text(f.username, color = C.White, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

// ====================================================================== conversation

data class ChatUiState(val partner: User? = null, val error: Throwable? = null)

@HiltViewModel
class ChatViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val chatRepository: ChatRepository,
    private val userRepository: UserRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {
    private val partnerId: String = checkNotNull(savedStateHandle["userId"])
    private val _state = MutableStateFlow(ChatUiState())
    val state = _state.asStateFlow()
    val myId: String? get() = (authRepository.session.value as? SessionState.SignedIn)?.user?.id

    val messages: StateFlow<List<Message>> =
        chatRepository.observeMessages(partnerId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        if (partnerId == myId) {
            _state.value = ChatUiState(error = AppError.NotFound)       // abort_if(self, 404)
        } else {
            viewModelScope.launch {
                try { _state.value = ChatUiState(partner = userRepository.getUser(partnerId)) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { _state.value = ChatUiState(error = e) }
            }
            // mark incoming messages read whenever new ones arrive while the screen is open (old: poll())
            viewModelScope.launch {
                messages.map { list -> list.count { it.receiverId == myId && it.readAt == null } }
                    .distinctUntilChanged().filter { it > 0 }
                    .collect { try { chatRepository.markRead(partnerId) } catch (e: CancellationException) { throw e } catch (e: Exception) { } }
            }
        }
    }

    fun send(text: String) {
        viewModelScope.launch {
            try { chatRepository.sendMessage(partnerId, text) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
    }
}

/** resources/views/chat/show.blade.php */
@Composable
fun ChatScreen(onBack: () -> Unit, onOpenProfile: (String) -> Unit, viewModel: ChatViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val partner = state.partner
    val listState = rememberLazyListState()
    var text by remember { mutableStateOf("") }

    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }

    if (partner == null) {
        if (state.error != null) CenterMessage(stringResource(state.error!!.messageRes())) else CenterLoading()
        return
    }

    Column(Modifier.fillMaxSize().widthIn(max = 576.dp).imePadding()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("←", color = C.White, fontSize = 20.sp, modifier = Modifier.clickable(onClick = onBack))
            Avatar(partner.avatarUrl, 40.dp)
            Text(partner.name, color = C.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenProfile(partner.id) })
        }
        HorizontalDivider(color = C.Zinc800)

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(messages, key = { it.id }) { m ->
                val mine = m.senderId == viewModel.myId
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Column(
                        Modifier.widthIn(max = 280.dp).clip(RoundedCornerShape(16.dp))
                            .background(if (mine) C.Pink600 else C.Zinc800).padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(m.body, color = C.White, fontSize = 14.sp)
                        Text(
                            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.createdAt)),
                            color = C.White, fontSize = 10.sp, textAlign = TextAlign.End,
                            modifier = Modifier.padding(top = 4.dp).fillMaxWidth().alpha(0.6f),
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = C.Zinc800)
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val send = { if (text.isNotBlank()) { viewModel.send(text); text = "" } }
            PillTextField(text, { text = it }, stringResource(R.string.message_hint), Modifier.weight(1f), 2000) { send() }
            PinkButton(stringResource(R.string.send), { send() })
        }
    }
}
