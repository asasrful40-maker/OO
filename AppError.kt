package com.mytok.app.core

/**
 * Typed errors that replace Laravel's abort()/validation exceptions.
 * The UI maps each one to a (Bengali) string resource, so repositories never touch Android resources.
 */
sealed class AppError(cause: Throwable? = null) : Exception(cause) {
    object NotFound : AppError()          // abort(404)
    object Forbidden : AppError()         // abort(403) / Firestore PERMISSION_DENIED
    object Network : AppError()
    object CannotFollowSelf : AppError()  // FollowController
    object CannotBanSelf : AppError()     // Admin\UsersController@toggleBan
    object CannotChangeOwnAdmin : AppError()
    object UsernameTaken : AppError()     // Rule::unique('users')
    object UsernameInvalid : AppError()   // alpha_dash|max:24
    object NameRequired : AppError()
    object VideoRequired : AppError()     // video.required
    object VideoType : AppError()         // video.mimetypes
    object VideoSize : AppError()         // video.max (100 MB)
    object AvatarType : AppError()
    object AvatarSize : AppError()        // max 3 MB
    object AdMedia : AppError()           // mimetypes + max 50 MB
    object InvalidUrl : AppError()
    object TitleRequired : AppError()
    object MediaRequired : AppError()
    class Unknown(cause: Throwable?) : AppError(cause)
}
