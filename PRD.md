# Repak — Product Requirements Document

| Field | Value |
| --- | --- |
| Product | Repak |
| Package | `id.rahadev.shareapk` |
| Current version | 2.2 (versionCode 4) |
| Platform | Android 8.0+ (API 26), target API 35 |
| Repository | https://github.com/RahadyanDev/repak |
| Status | v2.2 released; repository public since 2026-12-31 |
| Last updated | 2027-01-01 |

## 1. Overview

Repak is a small, native Android utility (Java, no third-party libraries) for
working with installed apps directly on the phone: share, save, back up,
clone, rename, re-icon, repackage under a unique package name, and install
split-APK bundles (`.apks`).

The name is short for "repackage", which is exactly what the app does: it
takes an installed app's APK files and repackages them — as-is for sharing or
backup, or edited (new label, new icon, new package name) as a clone that
installs side by side with the original.

## 2. Problem

Moving an app from one Android phone to another is harder than it should be:

- Most modern apps are **split APKs** (a base APK plus splits for CPU
  architecture, screen density, and language). Sending only the base APK
  usually fails to install or crashes on the receiving phone.
- The complete bundle format (`.apks`) cannot be opened by Android's default
  installer, so the receiver needs a separate split installer such as SAI.
- Some channels reject `.apk` attachments entirely (for example WhatsApp),
  forcing awkward renames.
- Running two copies of the same app (for example two accounts) normally
  requires a cloner app, and editing an app's name or icon requires desktop
  tooling.
- Backing up an installed app's APK for later reinstallation has no built-in
  Android flow.

Repak solves all of these in one ~150 KB app that works fully offline and
needs no account.

## 3. Goals

1. Share any installed app — including split apps as a complete `.apks`
   bundle — through Android's share sheet (Bluetooth, Quick Share, Telegram,
   Drive, etc.) in at most two taps.
2. Save and back up apps to shared storage with human-readable file names,
   surviving uninstall of Repak itself.
3. Clone an app on-device: new display name, new icon from a gallery image,
   and a unique package name, re-signed so the clone installs next to the
   original with separate data.
4. Install `.apk`, `.apks`, `.apkm`, `.xapk`, and `.zip`-of-APKs files,
   skipping splits that do not match the device, so a receiver only needs
   Repak — no separate split installer.
5. Stay tiny, dependency-free, and offline: no accounts, no network calls,
   no analytics.

## 4. Non-goals

- Backing up or restoring **app data** (requires root; out of scope).
- Bypassing signature checks, DRM, Play Integrity, or paid-license checks in
  cloned apps. Clones are re-signed with a new key, and apps that verify
  their original signature may refuse to run — this is documented, not
  worked around.
- Rewriting hardcoded package-name strings inside an app's dex code.
- Distributing through the Play Store. Repak uses `QUERY_ALL_PACKAGES` and
  `REQUEST_INSTALL_PACKAGES` and is intended for personal sideloading.
- Modifying app behavior beyond label, icon, and package identity.

## 5. Target users

- Android users who sideload apps and share APKs with friends or a second
  phone.
- Users who want a second copy of an app (for example a second account)
  without a heavyweight cloner.
- Tinkerers who want to rename/re-icon an app or keep APK backups of exact
  app versions.

## 6. User stories

- As a sender, I tap an app and send it via Bluetooth/Quick Share; if it is a
  split app, the receiver gets one complete `.apks` file, not a broken base
  APK.
- As a receiver, I open the `.apks` file and Repak installs it, even though
  Android's default installer cannot.
- As a WhatsApp user, I can send an app as `.zip` when `.apk` is rejected.
- As a user with two accounts, I clone an app with a new name, icon, and
  package so both copies coexist with separate data.
- As a cautious user, I back up an app version before updating it, and I can
  reinstall that exact version later from the Backup tab.
- As a sender to a phone without Repak, I can send Repak itself first so the
  receiver can install the bundle I send next.

## 7. Functional requirements

### 7.1 Apps tab

- FR-1: List all installed apps with icon, label, package name, version, and
  size; indicate split apps.
- FR-2: Search by app name or package name.
- FR-3: Filter by User / System / All; sort by name, size, or most recently
  installed.
- FR-4: Tapping an app offers: share, clone/edit, back up, save to
  `Download/Repak`, share as `.zip`, share base APK only (split apps, with a
  warning), and copy package name.
- FR-5: Long-press or checkbox multi-select to share or back up several apps
  at once.
- FR-6: Split apps are shared/saved/backed up as complete `.apks` bundles by
  default; single APKs keep the `.apk` extension.
- FR-7: Output files use friendly names (`AppName-version.apk`), never
  `base.apk`.

### 7.2 Clone / edit

- FR-8: Edit display label (rename).
- FR-9: Replace the icon with a gallery image, center-cropped square,
  including adaptive-icon handling; allow restoring the original icon before
  building.
- FR-10: Assign a unique package name, defaulting to `<package>.clone` and
  auto-uniquified (`.clone2`, `.clone3`, …) when already installed; validate
  package-name format.
- FR-11: Rewrite provider authorities and custom permissions that start with
  the old package name to avoid install conflicts; do not rename dex class
  names.
- FR-12: Clone split apps file by file and rebundle them into `.apks`.
- FR-13: Re-sign results on-device with a self-generated RSA key kept in
  Repak's private storage (`clone-signing.p12`), so later clones with the
  same package update earlier clones. Signing uses a hand-written APK
  Signature Scheme v2 signer.
- FR-14: Result actions: build & install, build & save, build & share.
- FR-15: Presets: "Clone" (label gets "Clone", unique `.clone` package) and
  "Edit only (original package)".
- FR-16: Warn when the chosen package equals the original (signature
  conflict; original must be uninstalled first, losing its data), when it is
  already installed, and confirm when it is new (installs side by side).

### 7.3 Backup tab

- FR-17: Backups are written to `Download/Repak/Backup` as
  `Name-version-yyyyMMdd-HHmm.apk` / `.apks` and remain available if Repak
  is uninstalled.
- FR-18: Also list legacy backups from `Download/KirimAPK/Backup`.
- FR-19: Tapping a backup offers install/restore, share, and delete (with
  confirmation).

### 7.4 Install tab

- FR-20: Install `.apk`, `.apks`, `.apkm`, `.xapk`, and `.zip` files
  containing APKs (including one level of nested bundles) via
  `PackageInstaller` sessions, the same mechanism SAI uses.
- FR-21: Filter out clearly incompatible splits by CPU architecture, screen
  density, and language (English splits are kept).
- FR-22: Register VIEW intent filters so Repak appears when opening `.apk`,
  `.apks`, `.apkm`, or `.xapk` files from a file manager.
- FR-23: "Send Repak to another phone" action so a receiver can install
  bundles.
- FR-24: Guide the user through Android's "install unknown apps" permission
  on first use, opening the relevant settings page when missing.
- FR-25: Translate install results and common failures (conflict,
  incompatible, invalid bundle, blocked, aborted, storage) into plain
  language.

## 8. Non-functional requirements

- NFR-1: Minimum Android 8 (API 26); target API 35.
- NFR-2: No third-party libraries; pure Java; APK size in the hundreds of KB.
- NFR-3: Fully offline; no accounts, tracking, or network access.
- NFR-4: Same package name and signing key across Repak releases so updates
  install in place; versionCode increases every release.
- NFR-5: The clone/signing engine (`Axml`, `Arsc`, `ZipIO`, `ApkSigner`,
  `ApkEditor`) is pure Java and desktop-testable (`test/TestClone.java`).
- NFR-6: Builds without Gradle (`aapt2` + `javac` + `d8` + `zipalign` +
  `apksigner`) locally and in GitHub Actions on every push.
- NFR-7: Stored entries in rewritten APKs stay correctly aligned (4 bytes
  generally, 4096 for `.so`, `resources.arsc` stored and 4-byte aligned) so
  clones pass `zipalign` and `apksigner verify`.

## 9. Technical architecture

- `MainActivity.java` — three-tab UI (Apps / Backup / Install), app list,
  clone editor, backup management, sharing/saving, install entry points.
- `Installer.java` — bundle extraction, split filtering, `PackageInstaller`
  sessions, install-permission flow, status descriptions.
- `ApkEditor.java` — orchestrates manifest patching, icon replacement, ZIP
  rewriting, split handling, and signing.
- `Axml.java` — binary `AndroidManifest.xml` parser/patcher (package, labels,
  provider authorities, custom permissions, task affinity / shared user ID).
- `Arsc.java` — minimal `resources.arsc` parser; resolves icon resource IDs
  to file paths and rewrites string-pool paths and the package name.
- `StringPool.java` — Android binary string-pool reader/writer (UTF-8 and
  UTF-16 pools).
- `ZipIO.java` — APK/ZIP reader/writer copying unchanged entries as raw
  compressed bytes with correct alignment.
- `ApkSigner.java` — self-signed RSA certificate generation, PKCS12 identity
  storage, hand-written APK Signature Scheme v2 signer.
- `ShareFileProvider.java` — minimal read-only content provider for sharing
  prepared files from cache.
- `build.py` — portable no-Gradle build; toolchain, keystore, and output are
  configurable via environment variables (see the header of `build.py`).
- `make_icon.py` — generates launcher/adaptive icons (overlapping clone
  squares, package cube, orange plus badge, teal-to-indigo gradient).

### Permissions

- `QUERY_ALL_PACKAGES` — list installed apps.
- `REQUEST_INSTALL_PACKAGES` — install APKs and bundles.

### Storage

- `Download/Repak` — saved APKs/bundles.
- `Download/Repak/Backup` — backups (plus legacy `Download/KirimAPK/Backup`
  read support).
- App-private storage — clone signing identity (`clone-signing.p12`) and
  temporary prepared files for sharing.

## 10. Known limitations and risks

- Clones are signed with a new key: banking, DRM, Play Integrity, and
  paid-license apps may refuse to run as clones.
- Hardcoded package-name strings in dex code are not rewritten; some apps
  may fail as clones even when installation succeeds.
- Backup covers APK/bundle files only, not app data.
- Editing an app while keeping its original package creates a signature
  conflict with the installed original.
- Split bundles need Repak, SAI, or another split installer on the receiving
  phone; Android's default installer cannot open `.apks`.
- `QUERY_ALL_PACKAGES` makes Play Store distribution unrealistic; Repak is a
  sideloading tool.
- Desktop tests cover the clone/signing engine (including cloning Repak
  itself and a 65 MB app, with `zipalign` and `apksigner` verification), but
  each release still needs on-device confirmation of the install-permission
  flow, `PackageInstaller` confirmations, file-manager intent handling, and
  backup listing across OEM skins.

## 11. Release process

1. Bump versionCode/versionName in `build.py` (or via environment).
2. Build the signed APK with the release keystore; verify with
   `apksigner verify` and `aapt2 dump badging`.
3. Commit source and the signed APK under `releases/Repak-vX.Y.apk`; push to
   `main`. GitHub Actions builds the APK on every push as a CI check.
4. Create the GitHub Release `vX.Y` with English release notes including
   size and SHA-256; the `release-asset.yml` workflow attaches the committed
   APK to the release using the built-in `GITHUB_TOKEN` (the push credential
   cannot call `uploads.github.com` directly).

## 12. Version history

- **v1.0 "Kirim APK"** (2026-12-30) — list/search/filter/sort installed apps,
  share via share sheet, multi-select, save to `Download/KirimAPK`, `.zip`
  option, split apps as `.apks` bundles.
- **v2.0 "Repak"** (2026-12-30) — renamed to Repak with a matching icon;
  added clone/edit (rename, re-icon, unique package, on-device re-signing),
  Backup tab, and the `.apks`/`.apkm`/`.xapk`/`.zip` installer with
  file-manager intent filters. Same package and signing key as v1, so it
  updates in place.
- Repository made public 2026-12-31.
- **v2.1** (2026-12-31) — full English UI (all tabs, dialogs, toasts,
  progress and error messages); documentation and release notes are
  English as well. Same package and signing key, updates v2.0 in place.
- **v2.2** (2027-01-01) — fixed backups/saves of split apps landing as
  `.bin` files: bundle extensions no longer declare an
  `application/octet-stream` MIME type to MediaStore (some OEM
  MediaProviders rewrite the display name to match the MIME type), the
  stored display name is verified and repaired after saving, and legacy
  `.bin` backups are renamed back to `.apk`/`.apks` in the Backup tab.

## 13. Future candidates

- "Save base APK only (.apk)" option for split apps, mirroring the existing
  share-base-only option.
- A license file (MIT or GPL-3.0 under consideration; none chosen yet).
- Batch clone, clone presets per app, and scheduled backups.
- Richer install diagnostics (per-split decisions, signature comparison).

## 14. Success criteria

- A split app shared from Repak installs successfully on another phone using
  only Repak on the receiving side.
- A clone installs side by side with the original, with the chosen name,
  icon, and package, and keeps separate data.
- Backups restore the exact app version that was backed up.
- The APK stays small, offline, and dependency-free across releases, and CI
  stays green on every push.
