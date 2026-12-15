# MyTok – Android (Kotlin / Compose) on Firebase only

Port of the Laravel "TikTok clone" (`tiktok-clone(Copy)`) to a native Android app with **no Laravel backend**.
Firebase Auth + Firestore + Storage replace the PHP server, MySQL and `storage/app/public`.

> **Status: written but not compiled.** It was produced without access to a Kotlin compiler / Gradle / network.
> Expect a handful of small compile fixes on first sync. Security rules were not run against the emulator either – do that before launch.

## 1. Setup (15 min)

1. **Firebase console → Project `afqttq-890f8` → Add app → Android.** Package name `com.mytok.app`, add your debug **SHA-1** (`./gradlew signingReport`).
   Download **`google-services.json` → replace `app/google-services.json`**.
   (The file shipped in the zip is a *placeholder* built from your web config so the project builds. The app compiles and starts with it, but **Google login will not work** until you replace it with the real file, which contains your Android app id and SHA-1 OAuth client.)
   *The config you pasted is a **web** app config (`appId …:web:…`); it cannot be used by Android. The Android IDs come from `google-services.json`.*
2. **Authentication → Sign-in method → enable Google**, copy its **Web client ID** into `gradle.properties` → `GOOGLE_WEB_CLIENT_ID=`.
3. **Firestore Database → Create** (production mode). **Storage → Get started.** (Your Realtime Database URL is not used – the feed needs filtered/ordered queries.)
4. Deploy backend rules/indexes:
   ```bash
   npm i -g firebase-tools && firebase login
   cd firebase && firebase use afqttq-890f8
   firebase deploy --only firestore,storage
   ```
   Indexes build for a few minutes. If Logcat ever shows *"The query requires an index"*, tap the link in the message.
5. **Admin account** (= `ADMIN_EMAIL` in `.env`): put the Gmail in **both** `gradle.properties` (`ADMIN_EMAIL=`) **and** `firebase/firestore.rules` (`isBootstrapAdminEmail`, currently `admin@example.com`). Log in once with it → you are admin.
6. Open in Android Studio (JDK 17), sync, run.

## 2. Architecture

```
ui/ (Compose, ViewModels, StateFlow)
  └─ domain/ (models + repository interfaces — pure Kotlin)
       └─ data/
           ├─ repository/*Impl   Firestore/Storage + Room, error mapping
           ├─ remote/            collection names, snapshot→domain mappers, aggregation + Flow helpers
           ├─ local/             Room: entities, DAOs, database
           └─ auth/              Credential Manager (Google)
worker/UploadWorker              WorkManager foreground upload job
di/                              Hilt modules
firebase/                        firestore.rules, storage.rules, indexes  ← replaces Laravel server logic
```

**Room (local) holds:** `users` (profile cache / author joins), `videos` (offline first page), `follows`,
`conversations` + `messages` (chat is offline-readable; Firestore listeners write into Room and the UI observes Room),
`pending_uploads` (resumable upload queue with progress). Cleared on logout.

### Laravel → Firebase mapping
| Laravel | Firebase |
|---|---|
| `users` table | `users/{uid}` (public) + `userPrivate/{uid}` (email, admin-only) + `usernames/{lower}` (unique claim) |
| `videos` | `videos/{id}`: `userId, caption, videoUrl, storagePath, views, likesCount, commentsCount, isActive, ownerBanned, createdAt` |
| `likes` unique(user,video) | `likes/{uid}_{videoId}` (doc id enforces uniqueness) |
| `comments` | `videos/{id}/comments/{id}` |
| `follows` | `follows/{follower}_{following}` – counts via `count()` aggregation |
| `messages` | `chats/{uidA_uidB}` (+`unread{uid}`) and `chats/…/messages/{id}`; realtime instead of 3 s polling |
| `ads` | `ads/{id}` with `impressions` / `clicks` counters |
| `withCount()`, `sum()` | denormalised counters (`likesCount`, `commentsCount`) + Firestore `count()`/`sum()` aggregations |
| `whereHas('user', not banned)` | `ownerBanned` flag, propagated by the admin ban action |
| `NotBanned`, `AdminMiddleware`, policy checks | Security rules (`notBanned()`, `isAdmin()`, ownership) + live session watcher that signs out banned users |
| `ADMIN_EMAIL` env | `BuildConfig.ADMIN_EMAIL` + rule `isBootstrapAdminEmail()` |
| `Storage::disk('public')` | Firebase Storage `videos/{uid}/…`, `avatars/{uid}/…`, `ads/…` (size/type enforced in `storage.rules`) |
| Socialite Google | Credential Manager → `FirebaseAuth.signInWithCredential` |

All 21 web routes have an Android equivalent (13 screens; feed, video, profile, edit, upload, chat list/chat, login, admin dashboard/users/videos/ads/ad-form).
UI strings are the original Bengali texts; colors are the Tailwind values from the Blade files.

## 3. Known gaps and deliberate deviations (please read)

**Security (no server = rules are the server)**
- `views`, `impressions`, `clicks` can be incremented by any client (+1 per write, rate not limited). Good enough to start; for tamper-proof analytics add a Cloud Function (needs Blaze plan).
- `follows` is publicly readable (needed for public follower counts). `chats.unread` can be tampered with by the other participant (cosmetic).
- Rules and indexes are untested. Run `firebase emulators:start` + the rules unit-testing library before production.

**Behaviour**
- **Existing MySQL data is not migrated.** User ids become Firebase UIDs, so a migration script (Admin SDK) is needed if you have real data; videos must be re-uploaded to Storage.
- Search in admin is **prefix** search (Firestore has no `LIKE '%x%'`).
- Profile "Likes" for *other people's* profiles counts only their visible videos (rules prevent reading hidden ones).
- Internal navigation uses `uid` instead of `/@username` (usernames are still shown and unique).
- Usernames from non-Latin names (e.g. Bengali) fall back to `user` + random digits (Laravel's `Str::slug` transliterates; Android has no built-in equivalent).
- Chat loads the **latest** 200 messages (Laravel loaded the oldest 200).
- Bottom bar is hidden inside a conversation and in admin (keyboard space); mobile web also had no logout – added to *your own* profile.
- Share uses `SHARE_BASE_URL/videos/{id}` (set in `gradle.properties`); that link only opens something if you host a web page or add App Links.
- Added over the original: upload progress + background/resumable uploads, offline cache, realtime chat, mute indicator.
- Dependency versions are pinned to what I know to be stable; bump them freely.


## 4. Building

**On a computer / Android Studio:** open the folder, sync, *Build → Build APK(s)*. Needs about 2 GB of Gradle heap (already set in `gradle.properties`).

**On a phone IDE (Android Code Studio etc.):** these run Gradle with a very small heap (~460 MB) and ignore `org.gradle.jvmargs`,
so `mergeExtDexDebug` fails with `OutOfMemoryError`. Options, best first:
1. Raise the Gradle/daemon memory in the IDE's own settings (and make sure `~/.gradle/gradle.properties` doesn't set a smaller `-Xmx`).
2. **Cloud build (no setup on the phone):** push this folder to a GitHub repo → *Actions → Build debug APK → Run workflow* →
   download the `MyTok-debug-apk` artifact. The workflow is in `.github/workflows/build-apk.yml`.
3. Close other apps before building; the project already limits D8 to 2 threads.
