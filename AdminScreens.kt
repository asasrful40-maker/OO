package com.mytok.app.ui.admin

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.mytok.app.domain.repository.AdminRepository
import com.mytok.app.domain.repository.AuthRepository
import com.mytok.app.ui.common.*
import com.mytok.app.ui.theme.AdminTheme
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

// ====================================================================== shared pieces

/** admin/layout.blade.php - the sidebar becomes a chip row on a phone. */
@Composable
fun AdminScaffold(
    current: String, onNavigate: (String) -> Unit, onBackToSite: () -> Unit,
    status: Int? = null, error: Throwable? = null, content: @Composable ColumnScope.() -> Unit,
) {
    AdminTheme {
        Column(Modifier.fillMaxSize().background(C.Slate100)) {
            Column(Modifier.fillMaxWidth().background(C.Slate900).padding(12.dp)) {
                Text(stringResource(R.string.admin_panel), color = C.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "admin/dashboard" to R.string.admin_dashboard, "admin/users" to R.string.admin_users,
                        "admin/videos" to R.string.admin_videos, "admin/ads" to R.string.admin_ads,
                    ).forEach { (route, label) ->
                        val sel = current.startsWith(route)
                        Text(
                            stringResource(label), fontSize = 14.sp, color = if (sel) C.White else Color(0xFFE2E8F0),
                            fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (sel) C.Slate800 else Color.Transparent)
                                .clickable { onNavigate(route) }.padding(horizontal = 12.dp, vertical = 8.dp),
                        )
                    }
                    Text(
                        stringResource(R.string.back_to_site), fontSize = 14.sp, color = C.Slate400,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onBackToSite).padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                status?.let {
                    Text(stringResource(it), color = Color(0xFF166534), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.Green100).padding(horizontal = 16.dp, vertical = 8.dp))
                }
                error?.let {
                    Text(stringResource(it.messageRes()), color = Color(0xFF991B1B), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.Red100).padding(horizontal = 16.dp, vertical = 8.dp))
                }
                content()
            }
        }
    }
}

@Composable
private fun Badge(text: String, bg: Color, fg: Color) {
    Text(text, color = fg, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 8.dp, vertical = 2.dp))
}

@Composable
private fun SmallButton(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Text(text, color = fg, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(4.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp))
}

@Composable
private fun BlueButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(onClick, modifier, enabled = enabled, shape = RoundedCornerShape(8.dp), colors = ButtonDefaults.buttonColors(containerColor = C.Blue600, contentColor = C.White)) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ConfirmDialog(@StringRes text: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, text = { Text(stringResource(text)) },
        confirmButton = { TextButton(onConfirm) { Text(stringResource(R.string.confirm_yes)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LoadMore(visible: Boolean, loading: Boolean, onClick: () -> Unit) {
    if (!visible) return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (loading) CircularProgressIndicator(color = C.Blue600) else BlueButton(stringResource(R.string.load_more), onClick)
    }
}

// ====================================================================== dashboard

data class DashboardUiState(val loading: Boolean = true, val data: DashboardData? = null, val error: Throwable? = null)

@HiltViewModel
class AdminDashboardViewModel @Inject constructor(private val repo: AdminRepository) : ViewModel() {
    private val _state = MutableStateFlow(DashboardUiState())
    val state = _state.asStateFlow()
    init {
        viewModelScope.launch {
            try { _state.value = DashboardUiState(false, repo.dashboard()) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { _state.value = DashboardUiState(false, null, e) }
        }
    }
}

@Composable
fun AdminDashboardScreen(onNavigate: (String) -> Unit, onBackToSite: () -> Unit, vm: AdminDashboardViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    AdminScaffold("admin/dashboard", onNavigate, onBackToSite, error = s.error) {
        Text(stringResource(R.string.admin_dashboard), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        val d = s.data
        if (s.loading) CircularProgressIndicator(color = C.Blue600)
        if (d != null) {
            val st = d.stats
            val cards = listOf(
                R.string.stat_users to st.users, R.string.stat_videos to st.videos, R.string.stat_likes to st.likes,
                R.string.stat_comments to st.comments, R.string.stat_messages to st.messages, R.string.stat_views to st.views,
                R.string.stat_ad_impressions to st.adImpressions, R.string.stat_ad_clicks to st.adClicks,
            )
            cards.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    row.forEach { (label, value) ->
                        SectionCard(Modifier.weight(1f)) {
                            Text(stringResource(label), color = C.Slate500, fontSize = 14.sp)
                            Text(formatNumber(value), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            SectionCard {
                Text(stringResource(R.string.top_videos), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                if (d.topVideos.isEmpty()) Text(stringResource(R.string.no_videos_admin), color = C.Slate400, fontSize = 14.sp)
                d.topVideos.forEach { v ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(v.caption?.takeIf { it.isNotBlank() }?.take(35) ?: (stringResource(R.string.video_fallback_title) + " #" + v.id.take(6)),
                            color = C.Blue600, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text("👁 ${v.views} · ♥ ${v.likesCount}", color = C.Slate500, fontSize = 14.sp)
                    }
                    HorizontalDivider(color = C.Slate100)
                }
            }
            SectionCard {
                Text(stringResource(R.string.ad_performance), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                if (d.topAds.isEmpty()) Text(stringResource(R.string.no_ads_dash), color = C.Slate400, fontSize = 14.sp)
                d.topAds.forEach { a ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(a.title, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("${a.impressions} imp · ${a.clicks} click · ${a.ctr}%", color = C.Slate500, fontSize = 14.sp)
                    }
                    HorizontalDivider(color = C.Slate100)
                }
            }
            SectionCard {
                Text(stringResource(R.string.new_users), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                d.recentUsers.forEach { u ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Avatar(u.user.avatarUrl, 32.dp)
                        Column(Modifier.weight(1f)) {
                            Text(u.user.name, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Text(u.email, color = C.Slate500, fontSize = 12.sp)
                        }
                        Text(humanDiff(u.user.createdAt), color = C.Slate400, fontSize = 12.sp)
                    }
                    HorizontalDivider(color = C.Slate100)
                }
            }
        }
    }
}

// ====================================================================== users

data class AdminUsersState(
    val items: List<AdminUser> = emptyList(), val loading: Boolean = true, val endReached: Boolean = false,
    val query: String = "", @StringRes val status: Int? = null, val error: Throwable? = null,
)

@HiltViewModel
class AdminUsersViewModel @Inject constructor(private val repo: AdminRepository, private val auth: AuthRepository) : ViewModel() {
    private val _state = MutableStateFlow(AdminUsersState())
    val state = _state.asStateFlow()
    private var cursor: Cursor? = null
    private val me get() = (auth.session.value as? SessionState.SignedIn)?.user

    init { load(true) }

    fun search(q: String) { _state.update { it.copy(query = q) }; load(true) }
    fun loadMore() = load(false)

    private fun load(reset: Boolean) {
        if (reset) cursor = null else if (_state.value.loading || _state.value.endReached) return
        _state.update { it.copy(loading = true, error = null, items = if (reset) emptyList() else it.items) }
        viewModelScope.launch {
            try {
                val p = repo.users(_state.value.query, cursor)
                cursor = p.nextCursor
                _state.update { it.copy(items = it.items + p.items, loading = false, endReached = p.nextCursor == null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(loading = false, error = e) } }
        }
    }

    fun toggleBan(row: AdminUser) = act { me ->
        val banned = repo.toggleBan(row.user, me)
        replace(row) { it.copy(user = it.user.copy(isBanned = banned)) }
        if (banned) R.string.user_banned_ok else R.string.user_unbanned_ok
    }

    fun toggleAdmin(row: AdminUser) = act { me ->
        val admin = repo.toggleAdmin(row.user, me)
        replace(row) { it.copy(user = it.user.copy(isAdmin = admin)) }
        R.string.admin_updated
    }

    private fun replace(row: AdminUser, f: (AdminUser) -> AdminUser) =
        _state.update { s -> s.copy(items = s.items.map { if (it.user.id == row.user.id) f(it) else it }) }

    private fun act(block: suspend (User) -> Int) {
        val me = me ?: return
        viewModelScope.launch {
            try { val res = block(me); _state.update { it.copy(status = res, error = null) } }
            catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error = e, status = null) } }
        }
    }
}

@Composable
fun AdminUsersScreen(onNavigate: (String) -> Unit, onBackToSite: () -> Unit, onOpenProfile: (String) -> Unit, vm: AdminUsersViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val me = (hiltViewModel<com.mytok.app.ui.login.SessionViewModel>().session.collectAsStateWithLifecycle().value as? SessionState.SignedIn)?.user
    var q by remember { mutableStateOf("") }
    var confirmAdmin by remember { mutableStateOf<AdminUser?>(null) }

    AdminScaffold("admin/users", onNavigate, onBackToSite, s.status, s.error) {
        Text(stringResource(R.string.user_mgmt), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp),
            placeholder = { Text(stringResource(R.string.search_hint)) },
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { vm.search(q) }),
        )
        s.items.forEach { row ->
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Avatar(row.user.avatarUrl, 36.dp)
                    Column(Modifier.weight(1f)) {
                        Text(row.user.name, color = C.Blue600, fontWeight = FontWeight.Medium, modifier = Modifier.clickable { onOpenProfile(row.user.id) })
                        Text(row.email, color = C.Slate500, fontSize = 12.sp)
                    }
                }
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${stringResource(R.string.col_videos)}: ${row.videosCount}", fontSize = 14.sp)
                    Text("${stringResource(R.string.col_followers)}: ${row.followersCount}", fontSize = 14.sp)
                    if (row.user.isBanned) Badge(stringResource(R.string.ban), C.Red100, C.Red700)
                    if (row.user.isAdmin) Badge(stringResource(R.string.admin_badge), C.Purple100, C.Purple700)
                }
                if (row.user.id != me?.id) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton(stringResource(if (row.user.isBanned) R.string.unban else R.string.ban), C.Red50, C.Red600) { vm.toggleBan(row) }
                        SmallButton(stringResource(if (row.user.isAdmin) R.string.remove_admin else R.string.make_admin), C.Purple50, C.Purple600) { confirmAdmin = row }
                    }
                }
            }
        }
        if (s.loading && s.items.isEmpty()) CircularProgressIndicator(color = C.Blue600)
        LoadMore(!s.endReached && s.items.isNotEmpty(), s.loading, vm::loadMore)
    }
    confirmAdmin?.let { row -> ConfirmDialog(R.string.confirm, { vm.toggleAdmin(row); confirmAdmin = null }, { confirmAdmin = null }) }
}

// ====================================================================== videos

data class AdminVideosState(
    val items: List<AdminVideo> = emptyList(), val loading: Boolean = true, val endReached: Boolean = false,
    @StringRes val status: Int? = null, val error: Throwable? = null,
)

@HiltViewModel
class AdminVideosViewModel @Inject constructor(private val repo: AdminRepository) : ViewModel() {
    private val _state = MutableStateFlow(AdminVideosState())
    val state = _state.asStateFlow()
    private var cursor: Cursor? = null

    init { loadMore() }

    fun loadMore() {
        if (_state.value.endReached || (_state.value.loading && _state.value.items.isNotEmpty())) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                val p = repo.videos(cursor); cursor = p.nextCursor
                _state.update { it.copy(items = it.items + p.items, loading = false, endReached = p.nextCursor == null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(loading = false, error = e) } }
        }
    }

    fun toggle(row: AdminVideo) = viewModelScope.launch {
        try {
            val active = repo.toggleVideo(row.video)
            _state.update { s -> s.copy(items = s.items.map { if (it.video.id == row.video.id) it.copy(video = it.video.copy(isActive = active)) else it },
                status = if (active) R.string.video_shown else R.string.video_hidden, error = null) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error = e, status = null) } }
    }

    fun delete(row: AdminVideo) = viewModelScope.launch {
        try {
            repo.deleteVideo(row.video)
            _state.update { s -> s.copy(items = s.items.filterNot { it.video.id == row.video.id }, status = R.string.video_deleted, error = null) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error = e, status = null) } }
    }
}

@Composable
fun AdminVideosScreen(onNavigate: (String) -> Unit, onBackToSite: () -> Unit, onOpenVideo: (String) -> Unit, vm: AdminVideosViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<AdminVideo?>(null) }

    AdminScaffold("admin/videos", onNavigate, onBackToSite, s.status, s.error) {
        Text(stringResource(R.string.video_mgmt), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        s.items.forEach { row ->
            val v = row.video
            SectionCard {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    VideoThumb(v.videoUrl, Modifier.size(width = 48.dp, height = 64.dp).clip(RoundedCornerShape(4.dp)).background(C.Slate200))
                    Column(Modifier.weight(1f)) {
                        Text(v.caption?.takeIf { it.isNotBlank() } ?: (stringResource(R.string.video_fallback_title) + " #" + v.id.take(6)),
                            color = C.Blue600, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { onOpenVideo(v.id) })
                        Text("@" + row.author?.username.orEmpty(), color = C.Slate500, fontSize = 14.sp)
                        Text("👁 ${v.views} · ♥ ${v.likesCount} · 💬 ${v.commentsCount}", fontSize = 12.sp, color = C.Slate500)
                    }
                    if (v.isActive) Badge(stringResource(R.string.active), C.Green100, C.Green700) else Badge(stringResource(R.string.hidden), C.Yellow100, C.Yellow700)
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(stringResource(if (v.isActive) R.string.hide else R.string.show), C.Slate100, C.Slate800) { vm.toggle(row) }
                    SmallButton(stringResource(R.string.delete), C.Red50, C.Red600) { confirm = row }
                }
            }
        }
        if (s.loading && s.items.isEmpty()) CircularProgressIndicator(color = C.Blue600)
        LoadMore(!s.endReached && s.items.isNotEmpty(), s.loading, vm::loadMore)
    }
    confirm?.let { row -> ConfirmDialog(R.string.confirm_delete_video, { vm.delete(row); confirm = null }, { confirm = null }) }
}

// ====================================================================== ads list

data class AdminAdsState(
    val items: List<Ad> = emptyList(), val loading: Boolean = true, val endReached: Boolean = false,
    @StringRes val status: Int? = null, val error: Throwable? = null,
)

@HiltViewModel
class AdminAdsViewModel @Inject constructor(private val repo: AdminRepository) : ViewModel() {
    private val _state = MutableStateFlow(AdminAdsState())
    val state = _state.asStateFlow()
    private var cursor: Cursor? = null

    init { loadMore() }

    fun loadMore() {
        if (_state.value.endReached || (_state.value.loading && _state.value.items.isNotEmpty())) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            try {
                val p = repo.ads(cursor); cursor = p.nextCursor
                _state.update { it.copy(items = it.items + p.items, loading = false, endReached = p.nextCursor == null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(loading = false, error = e) } }
        }
    }

    fun toggle(ad: Ad) = viewModelScope.launch {
        try {
            val active = repo.toggleAd(ad)
            _state.update { s -> s.copy(items = s.items.map { if (it.id == ad.id) it.copy(isActive = active) else it }, error = null) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error = e) } }
    }

    fun delete(ad: Ad) = viewModelScope.launch {
        try {
            repo.deleteAd(ad)
            _state.update { s -> s.copy(items = s.items.filterNot { it.id == ad.id }, status = R.string.ad_deleted, error = null) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(error = e, status = null) } }
    }
}

@Composable
fun AdminAdsScreen(onNavigate: (String) -> Unit, onBackToSite: () -> Unit, onNew: () -> Unit, onEdit: (String) -> Unit, vm: AdminAdsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Ad?>(null) }

    AdminScaffold("admin/ads", onNavigate, onBackToSite, s.status, s.error) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ad_mgmt), fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            BlueButton(stringResource(R.string.new_ad_btn), onNew)
        }
        if (!s.loading && s.items.isEmpty()) Text(stringResource(R.string.no_ads), color = C.Slate400, modifier = Modifier.fillMaxWidth().padding(32.dp))
        s.items.forEach { ad ->
            SectionCard {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ad.mediaType == AdMediaType.VIDEO) VideoThumb(ad.mediaUrl, Modifier.size(width = 48.dp, height = 64.dp).clip(RoundedCornerShape(4.dp)).background(C.Slate200))
                    else AsyncImage(ad.mediaUrl, null, Modifier.size(width = 48.dp, height = 64.dp).clip(RoundedCornerShape(4.dp)), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f)) {
                        Text(ad.title, fontWeight = FontWeight.Medium)
                        Text(ad.linkUrl.take(35), color = C.Blue600, fontSize = 12.sp, maxLines = 1)
                        if (!ad.advertiser.isNullOrBlank()) Text(ad.advertiser, color = C.Slate500, fontSize = 14.sp)
                    }
                }
                Text("${formatNumber(ad.impressions)} ${stringResource(R.string.col_impressions)} · ${formatNumber(ad.clicks)} ${stringResource(R.string.col_clicks)} · CTR ${ad.ctr}%",
                    fontSize = 14.sp, color = C.Slate500, modifier = Modifier.padding(vertical = 8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (ad.isActive) SmallButton(stringResource(R.string.active), C.Green100, C.Green700) { vm.toggle(ad) }
                    else SmallButton(stringResource(R.string.off), C.Slate200, Color(0xFF475569)) { vm.toggle(ad) }
                    SmallButton(stringResource(R.string.edit), C.Slate100, C.Slate800) { onEdit(ad.id) }
                    SmallButton(stringResource(R.string.delete), C.Red50, C.Red600) { confirm = ad }
                }
            }
        }
        if (s.loading && s.items.isEmpty()) CircularProgressIndicator(color = C.Blue600)
        LoadMore(!s.endReached && s.items.isNotEmpty(), s.loading, vm::loadMore)
    }
    confirm?.let { ad -> ConfirmDialog(R.string.confirm_delete_ad, { vm.delete(ad); confirm = null }, { confirm = null }) }
}

// ====================================================================== ad form (create / edit)

data class AdFormState(val loading: Boolean = false, val saving: Boolean = false, val ad: Ad? = null, val error: Throwable? = null, val saved: Boolean = false)

@HiltViewModel
class AdFormViewModel @Inject constructor(savedStateHandle: SavedStateHandle, private val repo: AdminRepository) : ViewModel() {
    private val adId: String? = savedStateHandle["adId"]
    private val _state = MutableStateFlow(AdFormState(loading = adId != null))
    val state = _state.asStateFlow()

    init {
        if (adId != null) viewModelScope.launch {
            try { _state.value = AdFormState(ad = repo.getAd(adId)) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { _state.value = AdFormState(error = e) }
        }
    }

    fun save(draft: AdDraft, media: Uri?) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val existing = _state.value.ad
                if (existing == null) repo.createAd(draft, media ?: throw com.mytok.app.core.AppError.MediaRequired)
                else repo.updateAd(existing, draft, media)
                _state.update { it.copy(saving = false, saved = true) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { _state.update { it.copy(saving = false, error = e) } }
        }
    }
}

/** admin/ads/_form.blade.php (used by create + edit) */
@Composable
fun AdFormScreen(onNavigate: (String) -> Unit, onBackToSite: () -> Unit, onSaved: (Int) -> Unit, vm: AdFormViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val editing = s.ad != null
    LaunchedEffect(s.saved) { if (s.saved) onSaved(if (editing) R.string.ad_updated else R.string.ad_added) }

    AdminScaffold("admin/ads", onNavigate, onBackToSite, error = s.error) {
        Text(stringResource(if (editing || s.loading) R.string.edit_ad else R.string.new_ad), fontSize = 24.sp, fontWeight = FontWeight.Bold)
        if (s.loading) { CircularProgressIndicator(color = C.Blue600); return@AdminScaffold }

        val ad = s.ad
        var title by remember(ad) { mutableStateOf(ad?.title.orEmpty()) }
        var advertiser by remember(ad) { mutableStateOf(ad?.advertiser.orEmpty()) }
        var link by remember(ad) { mutableStateOf(ad?.linkUrl.orEmpty()) }
        var active by remember(ad) { mutableStateOf(ad?.isActive ?: true) }
        var media by remember { mutableStateOf<Uri?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) media = it }

        SectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(title, { title = it.take(120) }, label = { Text(stringResource(R.string.ad_title_label)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(advertiser, { advertiser = it.take(120) }, label = { Text(stringResource(R.string.advertiser_label)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(link, { link = it.take(500) }, label = { Text(stringResource(R.string.link_label)) }, placeholder = { Text("https://example.com") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Column {
                    Text(stringResource(if (editing) R.string.media_label_edit else R.string.media_label_new), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }) {
                        Text(if (media != null) stringResource(R.string.file_selected) else stringResource(R.string.choose_file))
                    }
                    Text(stringResource(R.string.media_hint), color = C.Slate500, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(active, { active = it })
                    Text(stringResource(R.string.ad_active_label), fontSize = 14.sp)
                }
                BlueButton(stringResource(R.string.save), { vm.save(AdDraft(title, advertiser.ifBlank { null }, link, active), media) }, enabled = !s.saving)
            }
        }
    }
}
