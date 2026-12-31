# Repak

![Repak icon](icon-preview.png)

A native Android app (Java, no libraries) to share, save, back up, clone,
rename, re-icon, repackage under a unique package name, and install split
`.apks` bundles — all directly on the phone.

Package: `id.rahadev.shareapk` • Version 2.1 • Min Android 8 (API 26) • Target API 35
Icon: two overlapping squares (clone) + package cube + plus badge, teal–indigo gradient.

See [PRD.md](PRD.md) for the product requirements document.

## Features

**Apps tab**
- List of all installed apps: User / System / All filter, name/package
  search, sort by name / size / most recent.
- Tap an app → share (Bluetooth / Quick Share / etc. via the share sheet),
  clone/edit, back up, save to `Download/Repak`, share as `.zip` (for
  WhatsApp, which rejects `.apk`), copy package name.
- Check / long-press to select several: share or back up at once.
- Split apps are shared/backed up as complete `.apks` bundles.

**Clone / edit** (from tapping an app)
- Change the display name, change the icon from a gallery image
  (auto-cropped square, adaptive icons handled), assign a unique package
  name (default `<package>.clone`, automatically finds an unused one).
- Provider authorities and custom permissions are rewritten to avoid
  conflicts; dex class names are left untouched.
- Results are re-signed with an RSA key generated and stored in Repak's
  private storage (`clone-signing.p12`), so later clones can update earlier
  clones in place.
- Split apps are cloned file by file and rebundled into `.apks`.
- Result options: install immediately, save, or share.
- "Clone" and "Edit only (original package)" presets — the latter warns
  about the signature conflict with the original app.

**Backup tab**
- Backups are stored in `Download/Repak/Backup` as
  `Name-version-date.apk/.apks` (legacy backups in
  `Download/KirimAPK/Backup` are also listed). They survive uninstalling
  Repak.
- Tap a backup: install/restore, share, delete.

**Install tab**
- Installer for `.apk`, `.apks`, `.apkm`, `.xapk`, and `.zip` files
  containing APKs, using `PackageInstaller` sessions (the same mechanism
  SAI uses).
- Splits that do not match the phone (CPU architecture, screen density,
  other languages) are skipped automatically.
- Repak also appears as an option when opening `.apk`/`.apks`/`.apkm`/
  `.xapk` files from a file manager.
- "Send Repak to another phone" button so the receiver can install `.apks`.

## Notes / limitations

- Permissions: `QUERY_ALL_PACKAGES` (app list) and
  `REQUEST_INSTALL_PACKAGES` (installer). Intended for personal sideloading.
- Clones are signed with a new key: apps that verify their original
  signature (banking, DRM, Play Integrity, paid licenses) may refuse to run.
- Package names hardcoded in app code (dex) are not rewritten; some apps
  may fail as clones because of that.
- Backup covers APK/bundle files only, not app data (that needs root).
- The clone/signing engine (`Axml`, `Arsc`, `ZipIO`, `ApkSigner`,
  `ApkEditor`) is pure Java and desktop-tested: cloning Repak itself and a
  65 MB app produced new package/label/icon, `zipalign` OK, and a valid v2
  signature per `apksigner verify`. The test harness is in
  `test/TestClone.java`.

## Build

```bash
python3 build.py   # output: Repak.apk (or $OUT_APK)
```

No-Gradle build (aapt2 + javac + d8 + apksigner). Requires JDK 17, Android
SDK build-tools + platform `android.jar`, and Python Pillow for the icon.
Toolchain/keystore/output paths can be set via the environment variables
`BUILD_TOOLS`, `ANDROID_JAR`, `JAVA_HOME`, `KEYSTORE`, `KEYSTORE_PASS`,
`KEY_ALIAS`, `OUT_APK` (see the header of `build.py`). Without a specified
keystore, the build creates a new local one — an APK you build yourself
cannot update an official Repak install signed with a different key.
GitHub Actions (`.github/workflows/android.yml`) builds the APK on every
push.

---

Made by Brudzewo Muse AI
