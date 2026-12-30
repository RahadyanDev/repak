# Repak

![Icon Repak](icon-preview.png)

Aplikasi Android native (Java, tanpa library) untuk share, simpan, backup,
clone, rename, ganti icon, ganti package unik, dan install bundle split
`.apks` — semua langsung di HP.

Package: `id.rahadev.shareapk` • Versi 2.0 • Min Android 8 (API 26) • Target API 35
Icon: dua kotak bertumpuk (clone) + kubus paket + badge plus, gradasi teal–indigo.

## Fitur

Tab **Aplikasi**
- Daftar semua aplikasi terinstall: filter Pengguna / Sistem / Semua,
  pencarian nama/package, urut nama / ukuran / terbaru.
- Ketuk aplikasi → kirim (Bluetooth / Quick Share / dll lewat share sheet),
  clone/edit, backup, simpan ke `Download/Repak`, kirim sebagai `.zip`
  (untuk WhatsApp yang menolak `.apk`), salin nama package.
- Centang / tahan untuk pilih banyak: kirim atau backup sekaligus.
- Aplikasi split dikirim/dibackup sebagai bundle lengkap `.apks`.

**Clone / edit** (dari ketuk aplikasi)
- Ganti nama tampilan, ganti icon dari gambar galeri (otomatis crop persegi,
  termasuk menangani adaptive icon), ganti package unik
  (default `<package>.clone`, otomatis cari yang belum terpakai).
- Provider authority dan custom permission ikut diganti supaya tidak bentrok;
  nama class di dex tidak diubah.
- Hasil di-re-sign dengan kunci RSA yang dibuat & disimpan di penyimpanan
  privat Repak (`clone-signing.p12`), jadi clone berikutnya bisa menimpa
  clone sebelumnya sebagai update.
- Aplikasi split di-clone per file lalu dibungkus jadi `.apks`.
- Pilihan hasil: langsung install, simpan, atau kirim.
- Preset "clone" dan "edit saja (package asli)" — yang terakhir memperingatkan
  soal konflik tanda tangan dengan aplikasi asli.

Tab **Backup**
- Backup tersimpan di `Download/Repak/Backup` dengan nama
  `Nama-versi-tanggal.apk/.apks` (backup lama di `Download/KirimAPK/Backup`
  juga terbaca). Tetap aman walau Repak di-uninstall.
- Ketuk backup: install/restore, kirim, hapus.

Tab **Install**
- Installer `.apk`, `.apks`, `.apkm`, `.xapk`, dan `.zip` berisi APK memakai
  PackageInstaller session (mekanisme yang sama dengan SAI).
- Split yang tidak cocok dengan HP (arsitektur CPU, kepadatan layar, bahasa
  lain) otomatis dilewati.
- Repak juga muncul sebagai pilihan saat membuka file `.apk`/`.apks`/`.apkm`/
  `.xapk` dari file manager.
- Tombol "Kirim Repak ke HP lain" supaya penerima bisa install `.apks`.

## Catatan / batasan

- Permission `QUERY_ALL_PACKAGES` (daftar aplikasi) dan
  `REQUEST_INSTALL_PACKAGES` (installer). Untuk sideload pribadi.
- Clone ditandatangani kunci baru: aplikasi yang memeriksa tanda tangan asli
  (banking, DRM, Play Integrity, lisensi berbayar) mungkin menolak jalan.
- Nama package yang tertanam keras di kode aplikasi (dex) tidak diubah;
  sebagian aplikasi bisa gagal jalan sebagai clone karenanya.
- Backup hanya file APK/bundle, bukan data aplikasi (itu butuh root).
- Mesin clone/signer (`Axml`, `Arsc`, `ZipIO`, `ApkSigner`, `ApkEditor`)
  murni Java dan dites di desktop: clone Repak sendiri dan APK Muse 65 MB
  menghasilkan package/label/icon baru, zipalign OK, signature v2 valid
  menurut `apksigner verify`. Harness tes ada di `test/TestClone.java`.

## Build

```bash
python3 build.py   # hasil: Repak.apk (atau $OUT_APK)
```

Build tanpa Gradle (aapt2 + javac + d8 + apksigner). Butuh JDK 17, Android
SDK build-tools + platform android.jar, dan Python Pillow untuk icon.
Path toolchain/keystore/output bisa diatur lewat environment variable
`BUILD_TOOLS`, `ANDROID_JAR`, `JAVA_HOME`, `KEYSTORE`, `KEYSTORE_PASS`,
`KEY_ALIAS`, `OUT_APK` (lihat kepala `build.py`). Tanpa keystore yang
ditentukan, build membuat keystore lokal baru — APK hasil build sendiri
itu tidak bisa menimpa instalasi Repak resmi yang beda tanda tangan.
GitHub Actions (`.github/workflows/android.yml`) build APK tiap push.
