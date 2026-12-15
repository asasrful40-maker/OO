package com.mytok.app.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mytok.app.R
import com.mytok.app.domain.model.SessionState
import com.mytok.app.domain.model.User
import com.mytok.app.ui.admin.*
import com.mytok.app.ui.chat.ChatListScreen
import com.mytok.app.ui.chat.ChatScreen
import com.mytok.app.ui.common.CenterLoading
import com.mytok.app.ui.common.CenterMessage
import com.mytok.app.ui.feed.FeedScreen
import com.mytok.app.ui.login.LoginScreen
import com.mytok.app.ui.login.SessionViewModel
import com.mytok.app.ui.profile.EditProfileScreen
import com.mytok.app.ui.profile.ProfileScreen
import com.mytok.app.ui.theme.C
import com.mytok.app.ui.upload.UploadScreen
import com.mytok.app.ui.video.VideoDetailScreen

/** routes/web.php, as navigation destinations. */
object Routes {
    const val FEED = "feed"
    const val LOGIN = "login"
    const val VIDEO = "video/{videoId}?status={status}"
    const val PROFILE = "profile/{userId}?status={status}"
    const val EDIT_PROFILE = "settings/profile"
    const val UPLOAD = "upload"
    const val CHAT = "chat"
    const val CHAT_WITH = "chat/{userId}"
    const val ADMIN_DASHBOARD = "admin/dashboard"
    const val ADMIN_USERS = "admin/users"
    const val ADMIN_VIDEOS = "admin/videos"
    const val ADMIN_ADS = "admin/ads"
    const val ADMIN_AD_NEW = "admin/ads/new"
    const val ADMIN_AD_EDIT = "admin/ads/{adId}/edit"

    fun video(id: String, status: Int = 0) = "video/$id?status=$status"
    fun profile(id: String, status: Int = 0) = "profile/$id?status=$status"
    fun chatWith(id: String) = "chat/$id"
}

@Composable
fun MyTokRoot(sessionVm: SessionViewModel = hiltViewModel()) {
    val session by sessionVm.session.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route.orEmpty()
    val user = (session as? SessionState.SignedIn)?.user

    // Bottom bar = the mobile nav of layouts/app.blade.php (hidden on login, admin and inside a conversation).
    val showBottomBar = route.isNotEmpty() && route != Routes.LOGIN && route != Routes.CHAT_WITH && !route.startsWith("admin")

    Scaffold(
        containerColor = C.Black,
        bottomBar = { if (showBottomBar) BottomNav(nav, route, user) },
    ) { padding ->
        AppNavHost(nav, session, sessionVm, Modifier.padding(padding))
    }
}

@Composable
private fun BottomNav(nav: NavHostController, route: String, user: User?) {
    Column(Modifier.background(C.Black).navigationBarsPadding()) {
        HorizontalDivider(color = C.Zinc800)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
            NavItem("🏠", stringResource(R.string.nav_home), route == Routes.FEED) {
                nav.navigate(Routes.FEED) { popUpTo(Routes.FEED); launchSingleTop = true }
            }
            if (user != null) {
                NavItem("💬", stringResource(R.string.nav_chat), route == Routes.CHAT) { nav.navigate(Routes.CHAT) { launchSingleTop = true } }
                Text(
                    "＋", color = C.White, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(C.Pink600)
                        .clickable { nav.navigate(Routes.UPLOAD) { launchSingleTop = true } }.padding(horizontal = 12.dp, vertical = 4.dp),
                )
                NavItem("👤", stringResource(R.string.nav_me), route == Routes.PROFILE) { nav.navigate(Routes.profile(user.id)) { launchSingleTop = true } }
                if (user.isAdmin) NavItem("🛠", stringResource(R.string.nav_admin), false) { nav.navigate(Routes.ADMIN_DASHBOARD) }
            } else {
                Text(
                    stringResource(R.string.nav_login), color = C.Pink400, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { nav.navigate(Routes.LOGIN) }.padding(8.dp),
                )
            }
        }
    }
}

@Composable
private fun NavItem(icon: String, label: String, selected: Boolean, onClick: () -> Unit) {
    Column(Modifier.clickable(onClick = onClick).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(icon, fontSize = 20.sp)
        Text(label, fontSize = 12.sp, color = if (selected) C.White else C.Zinc400, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

/** `auth` middleware: guests are sent to the login screen. */
@Composable
private fun RequireAuth(session: SessionState, onLogin: () -> Unit, content: @Composable (User) -> Unit) {
    when (session) {
        SessionState.Loading -> CenterLoading()
        is SessionState.SignedOut -> { LaunchedEffect(Unit) { onLogin() }; CenterLoading() }
        is SessionState.SignedIn -> content(session.user)
    }
}

/** `admin` middleware: 403 for non-admins. */
@Composable
private fun RequireAdmin(session: SessionState, onLogin: () -> Unit, content: @Composable () -> Unit) {
    RequireAuth(session, onLogin) { user ->
        if (user.isAdmin) content() else CenterMessage(stringResource(R.string.err_admin_only))
    }
}

@Composable
private fun AppNavHost(nav: NavHostController, session: SessionState, sessionVm: SessionViewModel, modifier: Modifier) {
    val toLogin = { nav.navigate(Routes.LOGIN) { launchSingleTop = true }; Unit }
    val openProfile = { id: String -> nav.navigate(Routes.profile(id)) }
    val openVideo = { id: String -> nav.navigate(Routes.video(id)) }
    val adminNav = { dest: String -> nav.navigate(dest) { popUpTo(Routes.ADMIN_DASHBOARD); launchSingleTop = true }; Unit }
    val backToSite = { nav.navigate(Routes.FEED) { popUpTo(Routes.FEED) }; Unit }
    val statusArg = navArgument("status") { type = NavType.IntType; defaultValue = 0 }

    NavHost(nav, startDestination = Routes.FEED, modifier = modifier) {
        composable(Routes.FEED) { FeedScreen(onOpenProfile = { openProfile(it) }, onRequireLogin = toLogin) }

        composable(Routes.LOGIN) { LoginScreen(onLoggedIn = { nav.popBackStack() }, onBrowse = { nav.popBackStack() }) }

        composable(Routes.VIDEO, arguments = listOf(navArgument("videoId") { type = NavType.StringType }, statusArg)) {
            VideoDetailScreen(
                onOpenProfile = { openProfile(it) }, onRequireLogin = toLogin,
                onDeleted = { uid -> nav.navigate(Routes.profile(uid, R.string.video_deleted)) { popUpTo(Routes.VIDEO) { inclusive = true } } },
            )
        }

        composable(Routes.PROFILE, arguments = listOf(navArgument("userId") { type = NavType.StringType }, statusArg)) {
            ProfileScreen(
                myId = (session as? SessionState.SignedIn)?.user?.id,
                onOpenVideo = { openVideo(it) }, onEdit = { nav.navigate(Routes.EDIT_PROFILE) },
                onMessage = { nav.navigate(Routes.chatWith(it)) }, onRequireLogin = toLogin,
                onLogout = { sessionVm.signOut(); nav.navigate(Routes.FEED) { popUpTo(Routes.FEED) } },
            )
        }

        composable(Routes.EDIT_PROFILE) {
            RequireAuth(session, toLogin) { me ->
                EditProfileScreen(onSaved = {
                    nav.navigate(Routes.profile(me.id, R.string.profile_updated)) { popUpTo(Routes.PROFILE) { inclusive = true } }
                })
            }
        }

        composable(Routes.UPLOAD) {
            RequireAuth(session, toLogin) {
                UploadScreen(onUploaded = { id ->
                    nav.navigate(Routes.video(id, R.string.uploaded_ok)) { popUpTo(Routes.UPLOAD) { inclusive = true } }
                })
            }
        }

        composable(Routes.CHAT) { RequireAuth(session, toLogin) { ChatListScreen(onOpenChat = { nav.navigate(Routes.chatWith(it)) }) } }

        composable(Routes.CHAT_WITH, arguments = listOf(navArgument("userId") { type = NavType.StringType })) {
            RequireAuth(session, toLogin) { ChatScreen(onBack = { nav.popBackStack() }, onOpenProfile = { openProfile(it) }) }
        }

        // ---- admin ----
        composable(Routes.ADMIN_DASHBOARD) { RequireAdmin(session, toLogin) { AdminDashboardScreen(adminNav, backToSite) } }
        composable(Routes.ADMIN_USERS) { RequireAdmin(session, toLogin) { AdminUsersScreen(adminNav, backToSite, { openProfile(it) }) } }
        composable(Routes.ADMIN_VIDEOS) { RequireAdmin(session, toLogin) { AdminVideosScreen(adminNav, backToSite, { openVideo(it) }) } }
        composable(Routes.ADMIN_ADS) {
            RequireAdmin(session, toLogin) {
                AdminAdsScreen(adminNav, backToSite, onNew = { nav.navigate(Routes.ADMIN_AD_NEW) }, onEdit = { nav.navigate("admin/ads/$it/edit") })
            }
        }
        composable(Routes.ADMIN_AD_NEW) { RequireAdmin(session, toLogin) { AdFormScreen(adminNav, backToSite, onSaved = { nav.popBackStack() }) } }
        composable(Routes.ADMIN_AD_EDIT, arguments = listOf(navArgument("adId") { type = NavType.StringType })) {
            RequireAdmin(session, toLogin) { AdFormScreen(adminNav, backToSite, onSaved = { nav.popBackStack() }) }
        }
    }
}
