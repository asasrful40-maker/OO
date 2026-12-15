package com.mytok.app.ui.login

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mytok.app.BuildConfig
import com.mytok.app.R
import com.mytok.app.data.auth.GoogleSignInHelper
import com.mytok.app.domain.model.SessionState
import com.mytok.app.domain.repository.AuthRepository
import com.mytok.app.ui.common.ErrorBanner
import com.mytok.app.ui.theme.C
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** App-wide session holder (Auth::user()). Scoped to the Activity so every screen shares it. */
@HiltViewModel
class SessionViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val googleHelper: GoogleSignInHelper,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {
    val session: StateFlow<SessionState> = authRepository.session

    fun signOut() {
        viewModelScope.launch {
            googleHelper.clear(appContext)
            authRepository.signOut()
        }
    }
}

data class LoginUiState(val loading: Boolean = false, val googleError: Boolean = false)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val googleHelper: GoogleSignInHelper,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginUiState())
    val state = _state.asStateFlow()
    val session = authRepository.session

    fun signIn(activityContext: android.content.Context, webClientId: String) {
        if (_state.value.loading) return
        _state.update { LoginUiState(loading = true) }
        viewModelScope.launch {
            try {
                val token = googleHelper.getIdToken(activityContext, webClientId)
                authRepository.signInWithGoogle(token)
                _state.update { LoginUiState() }
            } catch (e: GetCredentialCancellationException) {
                _state.update { LoginUiState() }                      // user closed the sheet
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { LoginUiState(googleError = true) }   // 'গুগল লগইন ব্যর্থ হয়েছে...'
            }
        }
    }
}

/** resources/views/auth/login.blade.php */
@Composable
fun LoginScreen(onLoggedIn: () -> Unit, onBrowse: () -> Unit, viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val webClientId = BuildConfig.WEB_CLIENT_ID

    LaunchedEffect(session) { if (session is SessionState.SignedIn) onLoggedIn() }

    Box(Modifier.fillMaxSize().background(C.Black).padding(16.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 384.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .background(C.Zinc950).border(1.dp, C.Zinc800, RoundedCornerShape(16.dp)).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.app_name), color = C.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.login_tagline), color = C.Zinc400, textAlign = TextAlign.Center)
            Spacer(Modifier.height(32.dp))

            if (state.googleError) {
                ErrorBanner(stringResource(R.string.err_google)); Spacer(Modifier.height(16.dp))
            } else if ((session as? SessionState.SignedOut)?.banned == true) {
                ErrorBanner(stringResource(R.string.err_banned)); Spacer(Modifier.height(16.dp))
            }

            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(C.White)
                    .clickable(enabled = !state.loading) { viewModel.signIn(context, webClientId) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.ic_google), null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.google_continue), color = C.Black, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.browse_without_login), color = C.Zinc500, fontSize = 14.sp,
                modifier = Modifier.clickable { onBrowse() },
            )
        }
    }
}
