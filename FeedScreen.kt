package com.mytok.app.ui.feed

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.mytok.app.BuildConfig
import com.mytok.app.R
import com.mytok.app.domain.model.*
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.C

/** resources/views/feed/index.blade.php + _items.blade.php */
@Composable
fun FeedScreen(
    onOpenProfile: (String) -> Unit,
    onRequireLogin: () -> Unit,
    viewModel: FeedViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val me = (session as? SessionState.SignedIn)?.user
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        viewModel.events.collect { e ->
            when (e) {
                UiEvent.RequireLogin -> onRequireLogin()
                is UiEvent.Error -> snackbar.showSnackbar(context.getString(e.error.messageRes()))
                is UiEvent.Info -> snackbar.showSnackbar(context.getString(e.res))
            }
        }
    }

    // One shared player; only the visible page's PlayerView is attached to it.
    val player = remember {
        ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE; volume = 0f; playWhenReady = true }
    }
    DisposableEffect(Unit) { onDispose { player.release() } }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_PAUSE) player.pause() else if (e == Lifecycle.Event.ON_RESUME) player.play()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    var muted by rememberSaveable { mutableStateOf(true) }   // `let globalMuted = true`
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }

    Box(Modifier.fillMaxSize().background(C.Black)) {
        val items = state.items

        // Recreate the pager (and jump to page 0) whenever the tab / account changes.
        key(state.tab, me?.id) {
            val pagerState = rememberPagerState { items.size }
            val currentItem = items.getOrNull(pagerState.settledPage)

            LaunchedEffect(currentItem?.key) {
                val url = when (currentItem) {
                    is FeedItem.VideoItem -> currentItem.video.videoUrl
                    is FeedItem.AdItem -> currentItem.ad.takeIf { it.mediaType == AdMediaType.VIDEO }?.mediaUrl
                    null -> null
                }
                if (url != null) {
                    player.setMediaItem(MediaItem.fromUri(url)); player.prepare(); player.play()
                } else {
                    player.pause(); player.clearMediaItems()
                }
                currentItem?.let(viewModel::onShown)
                if (pagerState.settledPage >= items.size - 3) viewModel.loadMore()   // infinite scroll
            }

            if (items.isNotEmpty()) {
                VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize(), key = { items[it].key }) { page ->
                    when (val item = items[page]) {
                        is FeedItem.VideoItem -> VideoPage(
                            item = item, isCurrent = page == pagerState.settledPage, player = player,
                            isOwn = me?.id == item.video.userId,
                            following = item.video.userId in state.followingIds,
                            muted = muted, onToggleMute = { muted = !muted },
                            onOpenProfile = onOpenProfile,
                            onFollow = { viewModel.toggleFollow(item.video.userId) },
                            onLike = { viewModel.toggleLike(item.video) },
                            onComments = { viewModel.openComments(item.video.id) },
                            onShare = {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, "${BuildConfig.SHARE_BASE_URL}/videos/${item.video.id}")
                                }
                                context.startActivity(Intent.createChooser(send, null))
                            },
                        )
                        is FeedItem.AdItem -> AdPage(
                            item = item, isCurrent = page == pagerState.settledPage, player = player,
                            onToggleMute = { muted = !muted },
                            onClick = {
                                viewModel.onAdClick(item.ad)
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.ad.linkUrl)))
                                }
                            },
                        )
                    }
                }
            } else if (state.loading) {
                CenterLoading()
            } else if (state.error != null) {
                Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text(stringResource(state.error!!.messageRes()), color = C.Zinc500)
                    Spacer(Modifier.height(12.dp))
                    ZincButton(stringResource(R.string.retry), onClick = viewModel::retry)
                }
            } else {
                CenterMessage(
                    stringResource(if (state.tab == FeedTab.FOLLOWING) R.string.empty_following else R.string.empty_foryou),
                )
            }
        }

        // top tabs: For You | Following
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            FeedTabLabel(stringResource(R.string.menu_foryou), state.tab == FeedTab.FOR_YOU) { viewModel.selectTab(FeedTab.FOR_YOU) }
            if (me != null) {
                FeedTabLabel(stringResource(R.string.menu_following), state.tab == FeedTab.FOLLOWING) { viewModel.selectTab(FeedTab.FOLLOWING) }
            }
        }
        Text(
            if (muted) "🔇" else "🔊", fontSize = 18.sp,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 12.dp),
        )

        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))

        if (state.commentsFor != null) {
            CommentsSheet(
                state = state, myId = me?.id,
                onClose = viewModel::closeComments, onSend = viewModel::postComment, onDelete = viewModel::deleteComment,
            )
        }
    }
}

@Composable
private fun FeedTabLabel(text: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, color = if (selected) C.White else C.Zinc400, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.height(2.dp).width(32.dp).background(if (selected) C.White else Color.Transparent))
    }
}

/** Video (or poster) layer shared by video pages and video ads. object-contain == RESIZE_MODE_FIT. */
@Composable
private fun MediaLayer(url: String, isCurrent: Boolean, player: Player, onToggleMute: () -> Unit) {
    Box(
        Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onToggleMute),
    ) {
        VideoThumb(url, Modifier.fillMaxSize(), ContentScale.Fit)
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    setKeepContentOnPlayerReset(false)
                }
            },
            update = { it.player = if (isCurrent) player else null },
        )
    }
}

@Composable
private fun VideoPage(
    item: FeedItem.VideoItem, isCurrent: Boolean, player: Player, isOwn: Boolean, following: Boolean,
    muted: Boolean, onToggleMute: () -> Unit, onOpenProfile: (String) -> Unit,
    onFollow: () -> Unit, onLike: () -> Unit, onComments: () -> Unit, onShare: () -> Unit,
) {
    val v = item.video
    Box(Modifier.fillMaxSize().background(C.Zinc950)) {
        MediaLayer(v.videoUrl, isCurrent, player, onToggleMute)

        // caption block (bottom gradient)
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(start = 16.dp, top = 32.dp, end = 80.dp, bottom = 20.dp),
        ) {
            Text(
                "@" + item.author.username, color = C.White, fontWeight = FontWeight.Bold,
                modifier = Modifier.clickable { onOpenProfile(item.author.id) },
            )
            if (!v.caption.isNullOrBlank()) {
                Text(v.caption, color = C.White, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }

        // right-hand action column
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Box(contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.padding(bottom = 8.dp)) {
                    Avatar(
                        item.author.avatarUrl, 48.dp,
                        Modifier.clip(CircleShape).background(C.White).padding(2.dp).clickable { onOpenProfile(item.author.id) },
                    )
                }
                if (!isOwn && !following) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape).background(C.Pink600).clickable(onClick = onFollow),
                        contentAlignment = Alignment.Center,
                    ) { Text("+", color = C.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
            ActionButton("♥", v.likesCount.toString(), if (v.likedByMe) C.Red500 else C.White, onLike)
            ActionButton("💬", v.commentsCount.toString(), C.White, onComments)
            ActionButton("➦", stringResource(R.string.share), C.White, onShare)
        }
    }
}

@Composable
private fun ActionButton(icon: String, label: String, iconColor: Color, onClick: () -> Unit) {
    Column(
        Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(icon, color = iconColor, fontSize = 30.sp)
        Text(label, color = C.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun AdPage(item: FeedItem.AdItem, isCurrent: Boolean, player: Player, onToggleMute: () -> Unit, onClick: () -> Unit) {
    val ad = item.ad
    Box(Modifier.fillMaxSize().background(C.Zinc950)) {
        if (ad.mediaType == AdMediaType.VIDEO) {
            MediaLayer(ad.mediaUrl, isCurrent, player, onToggleMute)
        } else {
            AsyncImage(ad.mediaUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }

        Text(
            stringResource(R.string.sponsored), color = C.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(4.dp))
                .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 2.dp),
        )

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))))
                .padding(start = 16.dp, top = 32.dp, end = 16.dp, bottom = 20.dp),
        ) {
            Text(ad.advertiser?.takeIf { it.isNotBlank() } ?: ad.title, color = C.White, fontWeight = FontWeight.Bold)
            Text(ad.title, color = C.White, fontSize = 14.sp, modifier = Modifier.padding(bottom = 12.dp))
            PinkButton(stringResource(R.string.learn_more), onClick, Modifier.fillMaxWidth())
        }
    }
}

/** #commentModal */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentsSheet(
    state: FeedUiState, myId: String?, onClose: () -> Unit, onSend: (String) -> Unit, onDelete: (Comment) -> Unit,
) {
    var text by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onClose, containerColor = C.Zinc900, contentColor = C.White,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.75f).imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.comments_title), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("✕", fontSize = 20.sp, modifier = Modifier.clickable(onClick = onClose))
            }
            HorizontalDivider(color = C.Zinc800)

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.commentsLoading -> CenterMessage(stringResource(R.string.loading))
                    state.comments.isEmpty() -> CenterMessage(stringResource(R.string.no_comments))
                    else -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(state.comments, key = { it.id }) { c ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Avatar(c.author?.avatarUrl.orEmpty(), 36.dp)
                                Column(Modifier.weight(1f)) {
                                    Row {
                                        Text(c.author?.name.orEmpty(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            if (System.currentTimeMillis() - c.createdAt < 10_000) stringResource(R.string.just_now) else humanDiff(c.createdAt),
                                            color = C.Zinc500, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp),
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(c.body, fontSize = 14.sp)
                                }
                                if (c.userId == myId) {
                                    Text(stringResource(R.string.delete), color = C.Zinc500, fontSize = 12.sp, modifier = Modifier.clickable { onDelete(c) })
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = C.Zinc800)
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PillTextField(text, { text = it }, stringResource(R.string.comment_hint), Modifier.weight(1f), 500) {
                    onSend(text); text = ""
                }
                PinkButton(stringResource(R.string.send), { onSend(text); text = "" })
            }
        }
    }
}
