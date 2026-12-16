# QSync

An Android app that syncs selected device files to a GitHub repository.

## What it does

- **Authenticate** with a GitHub username + Personal Access Token (PAT).
- **Create a new repo** or **choose an existing one**.
- **Scan device files** (images, documents, audio, video) and list them for sync.
- **Uploads to the selected repo** using the GitHub Contents API.
- **Folder mapping:**
  - Pictures -> `Pictures/`
  - Documents -> `Documents/`
  - Audio -> `Audio/`
  - Video -> `Video/`
  - Other -> `Other/`
- **Default selection rule:** videos, audio, and files larger than **10 MB** are **not selected by default** (you can still select them manually).
- Tracks already-synced files locally to avoid re-uploading.

## Project

- Language: Kotlin
- UI: Android Views + Material 3
- Build: Gradle (AGP 8.5.2, Kotlin 1.9.24)
- Min SDK: 26 (Android 8.0)
- Target SDK: 34

## Build an APK

### Option A: GitHub Actions (recommended, no local Android SDK needed)

1. Push this project to a GitHub repository.
2. Open the **Actions** tab and run the **Build Android APK** workflow (or push to `main`).
3. Download the `QSync-debug-apk` artifact. It contains `app-debug.apk`.

The workflow installs the Android SDK and runs `./gradlew assembleDebug`.

### Option B: Build locally

Requirements:
- JDK 17
- Android SDK (platform 34, build-tools)
- ANDROID_HOME / ANDROID_SDK_ROOT configured

Commands:

```bash
# from the project root
./gradlew assembleDebug
```

The APK will be at:

```
app/build/outputs/apk/debug/app-debug.apk
```

Install on a connected device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## GitHub token permissions

Use a Personal Access Token (PAT):

- **Fine-grained PAT (recommended):** grant **Contents: Read and write** access to the target repository.
- **Classic PAT:** grant the `repo` scope (for private repos) or `public_repo` (for public repos only).

The token is stored encrypted on-device (EncryptedSharedPreferences).

## Notes / limits

- Uploads use the GitHub Contents API, which is simple and reliable for small files but has a per-file limit (practically ~100 MB; this app blocks files over 100 MB).
- For very large files or many files, a git-based/LFS sync would be more suitable; this app favors simplicity.
- "New files" are detected by scanning MediaStore and skipping items already marked as synced.
- The app requests media/document read permissions at runtime.

## Project structure

```
app/src/main/java/com/qsync/app/
  LoginActivity.kt     - GitHub token/username auth
  RepoActivity.kt      - create or pick a repository
  MainActivity.kt      - scan, select, and sync files
  FileScanner.kt       - MediaStore scan + default selection rules
  GitHubClient.kt      - GitHub REST API (auth, repos, upload)
  SyncWorker.kt        - background upload worker (WorkManager)
  Prefs.kt             - encrypted local storage
```
