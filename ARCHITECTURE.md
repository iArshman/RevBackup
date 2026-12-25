# RevBackup Architecture

RevBackup is an Android backup and restore application built with Kotlin, Jetpack Compose (Material 3 Expressive), Hilt DI, Room, DataStore, native C++ (zstd / AEGIS-256 / Argon2id), and privileged Root/Shizuku IPC.

The codebase uses a **3-module** architecture with clear package and folder boundaries inside each module:

```
:app       (@HiltAndroidApp, MainActivity, Compose UI, features, ViewModel, services, DataStore)
 ├── :engine  (backup/restore/schedule/vault engines, Room DB, privilege/AIDL daemon, archive/SBA, cloud/local)
 └── :crypto  (native C++/JNI: zstd, AEGIS-256, Argon2id — `revbackup_native` for `arm64-v8a` & `armeabi-v7a`)
```

### Dependency Graph (Zero Cycles)

```
:crypto   (no internal project dependencies — native CMake/JNI isolated from Kotlin/UI edits)
:engine   ──► :crypto   (UI-free; never depends on :app)
:app      ──► :engine, :crypto
```

---

## Modules (3 Total)

### 1. `:crypto` (`com.revbackup.crypto`)
Self-contained cryptography and native C/C++ library:
- **Kotlin wrappers** (`com.revbackup.core.crypto`, `com.revbackup.core.sba`): `RevVaultCrypto`, `RevVaultCryptoKdf`, `RevVaultCryptoStreams`, `RevSealedMetadata`, `RevRecoveryKit`, `RevNativeBridge`.
- **Native CMake/JNI** (`crypto/src/main/cpp/`): `revbackup_native` (`sba_crypto.c`, `sba_tar_fd.c`, `revbackup_native_jni.c`) built for `arm64-v8a` and `armeabi-v7a` using trimmed vendored `zstd`, `libaegis` (AEGIS-256), and `argon2`.

### 2. `:engine` (`com.revbackup.engine`)
UI-free Android library module containing all backup, restore, storage, indexing, privilege, and daemon logic:
- **Public API & Use Cases**: `com.revbackup.core.api` (`RevEngine`, `RevEngineFactory`, `EngineEnvironment`, `RevRequests`, `RevResult`), `com.revbackup.engine.api`, `com.revbackup.core.usecase`.
- **Engine Subpackages** (`com.revbackup.core.engine.*`):
  - `backup/` — `BackupPlanner`, `BackupPlanModels`, `BackupHealthScanner`, `RevAppBackupEngine`, `RevAppInspectorEngine`, `RevPrivilegedBackupEngine`, `RevPrivilegedBackupExternalAndMeta`.
  - `restore/` — `RevAppBackupRestoreEngine`, `RevAppBackupRestoreApkStage`, `RevPrivilegedRestoreEngine`, `RevPrivilegedRestoreDataParts`, `RevPrivilegedRestoreMetadata`.
  - `schedule/` — `RevScheduleRunner`, `RevScheduleExecution`, `RevScheduleRestoreAndQuickActions`, `ScheduleDispatchContracts`.
  - `vault/` — `RevVaultStore`, `RevVaultStoreCredentials`, `RevVaultStoreDestinationsAndAudit`, `RevVaultBrowserEngine`.
  - `common/` — `RevEngineImpl`, `RevBackupRestoreCoordinator`, `RevPrivilegedAppEngine`, `RevSpecialAndPathCoordinator`, `RevSystemCoordinator`, `RevQuickActionsEngine`, `RevLabsToolsEngine`, `RevOperationTracker`, `RevWorkerPool`, `DataSyncFgsRuntimeLedger`, `FriendlyErrorTranslator`, `StageTimer`, `TaskErrorPersistence`, `RevCloudCoordinatorContract` (+ channel-specific `RevCloudCoordinator` / `RevCloudCoordinatorFactory`).
- **Archive, SBA & Storage**: `com.revbackup.core.archive` (zstd/tar/LZ4/incremental), `com.revbackup.core.sba` (SBA container & live backup/restore), `com.revbackup.core.store` (`UnifiedManifest`, `UnifiedBackupStore`).
- **Models & Room Index**: `com.revbackup.core.model`, `com.revbackup.core.index` (`RevIndexDatabase` v3 via KSP, DAOs, entities, `RevIndexRepository`), `com.revbackup.app.RevFeatureFlags`.
- **Privilege, Security & Daemon**: `com.revbackup.core.privilege` (`PrivilegeManager`, `PrivilegeProvider`, `RootShell`, `ShizukuBridge`, `RevPathResolver`, `SecurityValidators`), `com.revbackup.core.security` (`RevSecurityGuards`), `com.revbackup.core.daemon` & AIDL (`IRevDaemon`, `IRevProgressCallback`), `com.revbackup.app.service` (`RevRootService`, `RevShizukuService`), `com.revbackup.core.installer`, `com.revbackup.core.phonedata`, `com.revbackup.core.system`, `com.revbackup.app.updater`.
- **Tests**: 34 unit/Robolectric test suites under `engine/src/test` + 1 cloud test suite under `engine/src/cloudTest`.

### 3. `:app` (`com.revbackup.app`)
Android application module owning UI, navigation, preferences, DI, and Android entry points:
- **Entry Points & DI**: `RevBackupApplication` (`@HiltAndroidApp`), `AppModule`, `MainActivity` (`@AndroidEntryPoint`), `ApkInstallerActivity`, `ShortcutsActivity`, `RevPlatformBridge`, foreground services & broadcast receivers (`com.revbackup.app.service`).
- **Preferences & Shared UI**: `com.revbackup.app.data.preferences` (`AppPreferencesRepository` via DataStore), `com.revbackup.app.ui.{theme,components,screens,viewmodel}` (`RevBackupViewModel` + split action files), Material 3 Expressive theme, bundled Geist & Geist Mono fonts, and app resources.
- **Feature Screens** (`com.revbackup.feature.*`): `onboarding`, `home`, `apps`, `backuprestore`, `folders`, `schedules`, `tools`, `settings` (screens, UI state models, and `components/`).
- **Tests**: 7 unit/Robolectric test suites under `app/src/test`.

All dependency versions and plugins are centralized in `gradle/libs.versions.toml`.

---

## Dual-Channel Build Support

Controlled by `-PREVBACKUP_CHANNEL` (or `REVBACKUP_CHANNEL` environment variable):
- **`beta` (default)**: Compiles `app/src/cloud`, `engine/src/cloud`, and `engine/src/cloudTest` (rclone + Telegram MTProto cloud backends and cloud UI).
- **`stable` (local-only / public)**: Pass `-PREVBACKUP_CHANNEL=stable` to compile `app/src/local` and `engine/src/local` stubs with zero cloud code or cloud dependencies.

Public repository syncing (`.github/workflows/sync-to-public.yml`) excludes `app/src/cloud`, `engine/src/cloud`, and `engine/src/cloudTest`.

---

## Critical Invariants

- **JNI Symbols**: `crypto/src/main/cpp/revbackup_native_jni.c` exports `Java_com_revbackup_core_sba_RevNativeBridge_*`. Keep `com.revbackup.core.sba.RevNativeBridge` synchronized with the C implementation.
- **AIDL & Services**: Keep `com.revbackup.core.ipc.IRevDaemon`, `IRevProgressCallback`, `RevRootService` (in `engine/src/main/AndroidManifest.xml`), `RevShizukuService`, and `com.revbackup.app.service.*` aligned with manifests and ProGuard/R8 rules.
- **Room Database & Stored Keys**: Keep `RevIndexDatabase` name/schema, DataStore keys, and vault credential/config storage layout backwards-compatible.
- **Backup Format Identifiers**: Keep internal manifest engine strings (e.g., `"revcore-incremental"`, `"revcore-zstd"`, `"revcore"`) unchanged for backwards compatibility with existing backups.
- **Signing & Release Config**: Do not modify `signingConfigs` in `app/build.gradle.kts` or `debug.keystore*`.
