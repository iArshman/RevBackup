<div align="center">

<h1>RevBackup</h1>

<p><strong>Fast, private, and complete Android backup &amp; restore — with or without root.</strong></p>

<p>
  Back up your apps, app data, messages, call logs, contacts, Wi-Fi networks, wallpapers, and custom folders locally on your device — with zero telemetry, zero ads, and zero vendor lock-in.
</p>

<p>
  <a href="https://github.com/iArshman/RevBackup/releases/latest">
    <img src="https://img.shields.io/badge/release-v1.0-38BDF8?style=flat-square&logo=github&logoColor=white" alt="Latest Release v1.0" />
  </a>
  <img src="https://img.shields.io/badge/Android-7.0%2B%20(API%2024%E2%80%9336)-2DD4BF?style=flat-square&logo=android&logoColor=white" alt="Android 7.0+ API 24-36" />
  <img src="https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin and Jetpack Compose" />
  <img src="https://img.shields.io/badge/encryption-AES--256--GCM%20%2B%20Argon2id-FB7185?style=flat-square&logo=lock&logoColor=white" alt="AES-256-GCM and Argon2id Encryption" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/license-Open%20Source-1E293B?style=flat-square" alt="Open Source License" />
  </a>
</p>

<p>
  <a href="#features">Features</a> &nbsp;·&nbsp;
  <a href="#access-modes">Access Modes</a> &nbsp;·&nbsp;
  <a href="#backup-layout">Backup Layout</a> &nbsp;·&nbsp;
  <a href="#getting-started">Getting Started</a> &nbsp;·&nbsp;
  <a href="#building-from-source">Build</a>
</p>

</div>

---

<a id="features"></a>
## Features

<table>
  <tr>
    <td width="50%" valign="top">
      <strong>Complete App Backups</strong><br />
      Back up base &amp; split APKs, private app data (CE &amp; DE), external data, OBB, media, runtime permissions, AppOps, battery whitelist, and install source — including secondary &amp; Work profiles.
    </td>
    <td width="50%" valign="top">
      <strong>Flexible Access Modes</strong><br />
      Run in <strong>Root</strong> mode (Magisk, KernelSU, APatch), <strong>Shizuku</strong> mode for rootless silent installs &amp; batch APK backups, or <strong>Standard</strong> mode with zero special setup.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Personal Data &amp; Folders</strong><br />
      Safeguard SMS/MMS &amp; RCS messages (with an offline message viewer), call logs, contacts, wallpapers, saved Wi-Fi networks, and any custom device folder.
    </td>
    <td width="50%" valign="top">
      <strong>Smart Storage Engines</strong><br />
      Choose between <strong>Full archives</strong> (<code>None</code>, <code>GZIP</code>, <code>LZ4</code>, <code>ZSTD</code>), <strong>Deduplicated Snapshots</strong>, or <strong>1:1 Delta Mirrors</strong> to cut backup time and disk usage.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Zero-Trust Encryption &amp; PC Recovery</strong><br />
      Encrypt backups with <strong>Argon2id + AES-256-GCM</strong> and sealed metadata. Every encrypted vault includes an open <strong>PC Recovery Kit</strong> for Linux, macOS, or Windows — no phone required.
    </td>
    <td width="50%" valign="top">
      <strong>Hands-Free Schedules</strong><br />
      Automate recurring backups with Wi-Fi, charging, and battery-level constraints, automatic retention pruning, and snapshot locking.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <strong>Built-in Installer &amp; Importer</strong><br />
      Install <strong>APK / APKS / XAPK / APKM</strong> bundles via Root or Shizuku, and import existing <strong>Swift Backup</strong> (<code>SBA1</code> &amp; zip) archives seamlessly.
    </td>
    <td width="50%" valign="top">
      <strong>Native In-App Updates</strong><br />
      Check for new GitHub releases, read release notes, and download &amp; install updates directly inside the app.
    </td>
  </tr>
</table>

---

<a id="access-modes"></a>
## Access Modes at a Glance

| Capability | Standard Mode | Shizuku Mode | Root Mode |
| --- | :---: | :---: | :---: |
| Installed &amp; Split APKs | Yes | Yes | Yes |
| Silent Batch App &amp; Bundle Install | Guided | Yes | Yes |
| Private App Data (CE / DE), Permissions &amp; AppOps | — | — | Yes |
| Messages (SMS/MMS/RCS), Call Logs, Contacts &amp; Wallpapers | Yes | Yes | Yes |
| Custom Folders | Yes | Yes | Yes |
| Saved Wi-Fi Networks, Bluetooth &amp; System Tools | — | — | Yes |

> **Root Compatibility:** Automatically detects your active root provider (Magisk, KernelSU, or APatch) and executes privileged operations cleanly.

---

<a id="backup-layout"></a>
## Backup Folder Layout

RevBackup organizes every backup into a clean, human-readable directory structure:

```text
RevBackup/
├── apps/
│   └── <packageName>/
│       └── <timestamp>/          # APKs, data, ext. data, OBB, media & metadata
├── phone_data/
│   ├── messages/
│   │   └── <timestamp>/          # SMS, MMS & RCS snapshots (viewable offline)
│   ├── call_logs/
│   │   └── <timestamp>/
│   ├── contacts/
│   │   └── <timestamp>/
│   ├── wallpaper/
│   │   └── <timestamp>/
│   └── wifi/
│       └── <timestamp>/
├── folders/
│   └── <folderId>/
│       └── <timestamp>/          # Custom user-selected directories
└── adb/
    └── <scope>/
        └── <timestamp>/          # ADB / system scopes
```

- **Multi-User &amp; Work Profiles:** Backups from secondary Android users record their source `userId` in the snapshot manifest so restores target the right profile.
- **Backward Compatible:** Existing backups created with older flat folder layouts remain discoverable and restorable.

---

<a id="getting-started"></a>
## Getting Started

1. **Download** the latest APK from [**GitHub Releases**](https://github.com/iArshman/RevBackup/releases/latest).
2. **Install &amp; Set Up** in two quick steps:
   - Grant **Storage** and **Notification** permissions.
   - Pick **Root**, **Shizuku**, or **Standard** mode — RevBackup verifies your access automatically.
3. **Start Backing Up** — choose individual apps with per-part toggles, run a one-tap batch backup, or enable automated schedules.

---

<a id="building-from-source"></a>
## Building from Source

```bash
# Build debug APK
./gradlew :app:assembleDebug

# Run unit tests
./gradlew :revcore:testDebugUnitTest :app:testDebugUnitTest
```

---

## License &amp; Privacy

RevBackup is open-source software built with Kotlin and Jetpack Compose. See [`LICENSE`](LICENSE) for licensing details.

Your backups stay strictly on your device — no telemetry, no accounts required, and no third-party servers.

<div align="center">
  <sub>Built by <a href="https://github.com/iArshman">iArshman</a> &nbsp;·&nbsp; <a href="https://github.com/iArshman/RevBackup/releases">Releases</a> &nbsp;·&nbsp; <a href="https://github.com/iArshman/RevBackup/issues">Report an Issue</a></sub>
</div>
