<div align="center">

# Storage Backup Files

### *Next-Generation Android Storage Manager, AES-256 Encrypted Backup Engine & Smart Cleaner*

<p>
  <img src="https://img.shields.io/badge/Platform-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Platform Android" />
  <img src="https://img.shields.io/badge/Kotlin-2.2.10-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin 2.2.10" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose Material 3" />
  <img src="https://img.shields.io/badge/API-24%2B%20(Android%207.0--16)-00C853?style=for-the-badge" alt="API 24+" />
  <img src="https://img.shields.io/badge/Encryption-AES--256%20GCM-FF6D00?style=for-the-badge&logo=letsencrypt&logoColor=white" alt="AES-256 GCM" />
</p>

<p>
  <strong>Storage Backup Files</strong> is a sleek, cyber-violet Material 3 Android utility engineered for real-time storage telemetry, deep file management, SHA-256 duplicate cleanup, and military-grade encrypted local backups powered by Jetpack Compose, Room, DataStore, and Foreground Services.
</p>

</div>

---

## ✨ Core Highlights & Capabilities

| Module | Real Android Capabilities |
| :--- | :--- |
| **📊 Live Storage Overview** | Real-time `StatFs` volume calculation (Total, Used, Free GB & percentage) refreshed automatically on lifecycle `ON_RESUME`. |
| **📁 Smart File Manager** | Direct `MediaStore` & Storage Access Framework (`SAF`) directory browsing, multi-file document picking, `FileProvider` Open & Share intents, Rename, and confirmation-guarded Delete. |
| **🔍 Debounced Live Search** | Real-time SQL-backed `MediaStore.Files` querying with 300ms coroutine debounce and multi-axis filters (**Type**, **Size**, **Date Range**). |
| **🍩 Storage Analyzer** | Background `Dispatchers.IO` media scanner summing actual byte footprints across Images, Videos, Audio, Documents, APKs, and System/Other categories with a custom Canvas donut chart. |
| **🧹 Deep Storage Cleaner** | Detects **Large Files (>50MB)**, **SHA-256 Chunk-Hashed Duplicates**, **Old Files (>90 days)**, **Unused APKs**, and **App Cache**—with real recursive deletion & space reclamation. |
| **🔐 Encrypted Backup Engine** | Runs via a persistent `BackupService` foreground notification; supports **ZIP Compression**, **AES-256 GCM + PBKDF2WithHmacSHA256**, **Room-tracked Duplicate Skipping**, and **Pause / Resume / Cancel**. |
| **♻️ One-Tap Restore & Logs** | Persistent **Room Database** history grouped by date (`Completed` / `Failed` diagnostics) and full reverse-extraction + decryption with password verification. |
| **⚙️ Persisted Preferences** | Backed by **Jetpack Preferences DataStore** for SAF target folder persistence, compression/duplicate toggles, notifications, cache diagnostics, and live `PackageManager` version telemetry. |

---

## 🛡️ Security & Backup Pipeline

All encrypted backups utilize **zero-knowledge in-memory key derivation**—your master password is never stored on disk or in Room/DataStore.

1. **Key Derivation:** `PBKDF2WithHmacSHA256` with **65,536 iterations**, 256-bit key length, and a cryptographically random 16-byte salt per archive.
2. **Authenticated Encryption:** `AES/GCM/NoPadding` with a 128-bit authentication tag and a unique 12-byte Initialization Vector (IV) prepended to the output stream.
3. **Deduplication:** File contents are hashed with `SHA-256` and indexed in Room (`backed_up_file_hashes`) to skip redundant copies across incremental runs.

---

## 🏗️ Architecture & Data Flow

Built with **MVVM + Repository Pattern**, keeping all `MediaStore`, `ContentResolver`, `Cipher`, `Room`, and `DataStore` I/O strictly off the main thread on `Dispatchers.IO`.

```mermaid
flowchart TD
    UI[Jetpack Compose M3 Screens] --> VM[BackupViewModel - StateFlow]
    VM --> FR[FileRepository]
    VM --> BR[BackupRepository]
    VM --> DS[SettingsDataStore]
    FR --> MS[Android MediaStore & StatFs]
    FR --> FS[SAF / FileProvider / Cache]
    BR --> ROOM[(Room AppDatabase)]
    BR --> SVC[BackupService Foreground Notification]
    BR --> CRYPTO[ZipOutputStream + AES-256 GCM]
```

### 📂 Project Structure

```text
app/src/main/java/com/example/
├── MainActivity.kt                  # Edge-to-edge host activity
├── data/
│   ├── dao/BackupDao.kt             # Room DAO for records & SHA-256 hashes
│   ├── database/AppDatabase.kt      # Room SQLite database singleton
│   ├── datastore/SettingsDataStore.kt # Preferences DataStore manager
│   └── entity/                      # BackupRecord & BackedUpFileHash entities
├── model/BackupModels.kt            # UI & domain state models + Screen routes
├── repository/
│   ├── FileRepository.kt            # MediaStore queries, StatFs, cleaner & intents
│   └── BackupRepository.kt          # Zip, AES-GCM crypto, SAF copy & restore
├── service/BackupService.kt         # Foreground Service with live progress alerts
├── ui/
│   ├── components/                  # Reusable M3 cards, donut charts & gradients
│   ├── navigation/NavGraph.kt       # Navigation Compose routing & bottom bar
│   ├── screens/                     # 11 Compose Material 3 screens & sheets
│   └── theme/                       # Cyber-violet Color, Typography & Theme
├── util/SystemHelper.kt             # Runtime permissions, network, haptics & alerts
└── viewmodel/BackupViewModel.kt     # Reactive StateFlow orchestration
```

---

## 🛠️ Tech Stack

| Category | Technology |
| :--- | :--- |
| **Language & Build** | Kotlin `2.2.10` • Android Gradle Plugin `9.1.1` • Gradle `9.3.1` • KSP `2.3.5` |
| **UI & Design** | Jetpack Compose BOM `2024.09.00` • Material Design 3 • Navigation Compose `2.8.9` |
| **Persistence** | Room `2.7.0` • Jetpack Preferences DataStore `1.1.7` |
| **Storage & System** | AndroidX DocumentFile `1.0.1` • FileProvider • Foreground Service (`dataSync`) |
| **Concurrency** | Kotlin Coroutines & Flow `1.10.2` • Lifecycle Runtime Compose `2.8.7` |

---

## 🔐 Permissions & Scoped Storage Compliance

| Permission | API Scope | Purpose |
| :--- | :--- | :--- |
| `READ_MEDIA_IMAGES` / `VIDEO` / `AUDIO` | Android 13+ (API 33+) | Granular media indexing for Backup, Search, Analyzer & Cleaner |
| `READ_EXTERNAL_STORAGE` | Android 12 & below (`maxSdkVersion="32"`) | Legacy media & file enumeration |
| `WRITE_EXTERNAL_STORAGE` | Android 10 & below (`maxSdkVersion="29"`) | Direct legacy storage writes |
| `MANAGE_EXTERNAL_STORAGE` | Android 11+ (Optional) | Broad file manager access if explicitly granted in System Settings |
| `POST_NOTIFICATIONS` | Android 13+ (API 33+) | Live foreground backup progress & completion alerts |
| `FOREGROUND_SERVICE_DATA_SYNC` | Android 14+ (API 34+) | Reliable background execution for large backup & restore jobs |

---

## 🚀 Automated CI/CD & GitHub Releases

This repository includes an automated GitHub Actions pipeline (`.github/workflows/android-release.yml`) that:

1. **Builds the APK automatically** on every push to `main`/`master`, version tag (`v*`), pull request, or manual dispatch.
2. **Packages cleanly without debug naming** — outputs a cleanly named `Storage-Backup-Files-v<version>.apk` asset with SHA-256 verification.
3. **Auto-publishes to GitHub Releases** with a formatted release overview, feature summary, checksum, and attached `README.md`.

### Optional: Production Release Signing Setup

Out of the box, CI signs builds cleanly using the repository's deterministic keystore so releases work immediately with zero configuration. To switch CI to your own Google Play / Production upload keystore, add these **Repository Secrets** in **Settings → Secrets and variables → Actions**:

- `RELEASE_KEYSTORE_BASE64` — Base64-encoded `.jks` keystore (`base64 -w 0 my-upload-key.jks`)
- `STORE_PASSWORD` — Keystore password
- `KEY_PASSWORD` — Key password for alias `upload`

### Local Build

```bash
git clone <your-repo-url>
cd Storage-Backup-Files
./gradlew assembleDebug
```

---

<div align="center">
  <sub>Built with Kotlin & Jetpack Compose • Material Design 3 • Android API 24–36</sub>
</div>
