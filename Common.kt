package com.mytok.app.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.videoFrameMillis
import com.mytok.app.R
import com.mytok.app.core.AppError
import com.mytok.app.ui.theme.C

/** One-shot events from ViewModels (Laravel: redirect to login / flash message). */
sealed interface UiEvent {
    data object RequireLogin : UiEvent
    data class Error(val error: Throwable) : UiEvent
    data class Info(@StringRes val res: Int) : UiEvent
}

/** Maps typed errors to the same Bengali messages the Laravel validation/abort calls produced. */
@StringRes
fun Throwable.messageRes(): Int = when (this) {
    AppError.NotFound -> R.string.err_not_found
    AppError.Forbidden -> R.string.err_forbidden
    AppError.Network -> R.string.err_network
    AppError.CannotFollowSelf -> R.string.err_self_follow
    AppError.CannotBanSelf -> R.string.err_self_ban
    AppError.CannotChangeOwnAdmin -> R.string.err_self_admin
    AppError.UsernameTaken -> R.string.err_username_taken
    AppError.UsernameInvalid -> R.string.err_username_invalid
    AppError.NameRequired -> R.string.err_name_required
    AppError.VideoRequired -> R.string.err_video_required
    AppError.VideoType -> R.string.err_video_type
    AppError.VideoSize -> R.string.err_video_size
    AppError.AvatarType -> R.string.err_avatar_type
    AppError.AvatarSize -> R.string.err_avatar_big
    AppError.AdMedia -> R.string.err_ad_media
    AppError.InvalidUrl -> R.string.err_url_invalid
    AppError.TitleRequired -> R.string.err_title_required
    AppError.MediaRequired -> R.string.err_media_required
    else -> R.string.err_unknown
}

/** Laravel Carbon::diffForHumans() (English, as the original output). */
fun humanDiff(millis: Long, now: Long = System.currentTimeMillis()): String {
    val s = ((now - millis) / 1000).coerceAtLeast(0)
    fun u(n: Long, w: String) = "$n $w${if (n == 1L) "" else "s"} ago"
    return when {
        s < 60 -> u(s, "second")
        s < 3600 -> u(s / 60, "minute")
        s < 86400 -> u(s / 3600, "hour")
        s < 604800 -> u(s / 86400, "day")
        s < 2592000 -> u(s / 604800, "week")
        s < 31536000 -> u(s / 2592000, "month")
        else -> u(s / 31536000, "year")
    }
}

fun formatNumber(n: Long): String = "%,d".format(n)

@Composable
fun Avatar(url: String, size: Dp, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(CircleShape).background(C.Zinc800),
    )
}

/** <video src="...#t=0.5"> poster frame. */
@Composable
fun VideoThumb(url: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    AsyncImage(
        model = ImageRequest.Builder(context).data(url).videoFrameMillis(500).build(),
        contentDescription = null, contentScale = contentScale, modifier = modifier,
    )
}

@Composable
fun PinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Button(
        onClick = onClick, enabled = enabled, modifier = modifier, shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = C.Pink600, contentColor = C.White,
            disabledContainerColor = C.Pink600.copy(alpha = 0.5f), disabledContentColor = C.White.copy(alpha = 0.7f),
        ),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

@Composable
fun ZincButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(containerColor = C.Zinc800, contentColor = C.White),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

/** bg-red-600/20 text-red-300 */
@Composable
fun ErrorBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = C.Red300, fontSize = 14.sp,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(C.Red600.copy(alpha = 0.2f)).padding(12.dp),
    )
}

/** bg-green-600/20 text-green-300 */
@Composable
fun StatusBanner(text: String, modifier: Modifier = Modifier) {
    Text(
        text, color = C.Green300, fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = modifier.fillMaxWidth().background(C.Green600.copy(alpha = 0.2f)).padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun CenterMessage(text: String, modifier: Modifier = Modifier, color: Color = C.Zinc500) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, color = color, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(24.dp))
    }
}

@Composable
fun CenterLoading(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.Pink600) }
}

/** rounded-lg border border-zinc-700 bg-zinc-900 p-3 focus:border-pink-500 */
@Composable
fun DarkField(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    label: String? = null, hint: String? = null, minLines: Int = 1, maxLength: Int = Int.MAX_VALUE,
) {
    OutlinedTextField(
        value = value, onValueChange = { if (it.length <= maxLength) onChange(it) },
        modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), minLines = minLines,
        label = label?.let { { Text(it) } }, placeholder = hint?.let { { Text(it, color = C.Zinc500) } },
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = C.Pink500, unfocusedBorderColor = C.Zinc700,
            focusedContainerColor = C.Zinc900, unfocusedContainerColor = C.Zinc900,
            focusedTextColor = C.White, unfocusedTextColor = C.White, cursorColor = C.White,
            focusedLabelColor = C.Zinc400, unfocusedLabelColor = C.Zinc400,
        ),
    )
}

/** rounded-full bg-zinc-800 px-4 py-2 (comment + chat inputs) */
@Composable
fun PillTextField(
    value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier,
    maxLength: Int, onSend: () -> Unit,
) {
    Box(
        modifier.clip(CircleShape).background(C.Zinc800).padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(hint, color = C.Zinc500, fontSize = 16.sp)
        BasicTextField(
            value = value, onValueChange = { if (it.length <= maxLength) onChange(it) },
            singleLine = true, cursorBrush = SolidColor(C.White),
            textStyle = TextStyle(color = C.White, fontSize = 16.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSend = { onSend() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.White).padding(16.dp),
        content = content,
    )
}

@Composable
fun outlinedAdminButtonBorder() = BorderStroke(1.dp, C.Slate200)

@Composable
fun loadingText() = stringResource(R.string.loading)
