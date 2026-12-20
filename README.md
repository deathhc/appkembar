# AppKembar — Kloner Aplikasi Android

**Satu aplikasi, dua ruang.** AppKembar membuat salinan (clone) dari aplikasi yang terpasang di HP Android, lengkap dengan nama sendiri, nama paket baru, ikon di layar utama, dan ruang data yang terpisah — jadi aplikasi asli dan kembarannya bisa dibuka bersamaan (misalnya untuk dua akun WhatsApp, dua akun game, dsb). Tanpa root, tanpa server, semua proses di perangkat.

| Beranda (lanskap) | Buat Kembaran | Kembaran Saya | Tentang |
| --- | --- | --- | --- |
| ![Beranda](docs/screenshots/01_home_landscape.png) | ![Sheet](docs/screenshots/02_sheet_landscape.png) | ![Kembaran](docs/screenshots/03_clones_landscape.png) | ![Tentang](docs/screenshots/04_about_landscape.png) |

| Beranda (HP) | Buat Kembaran (HP) | Kembaran (HP) | Mode gelap |
| --- | --- | --- | --- |
| ![HP](docs/screenshots/06_home_portrait.png) | ![Sheet HP](docs/screenshots/07_sheet_portrait.png) | ![Kembaran HP](docs/screenshots/08_clones_portrait.png) | ![Gelap](docs/screenshots/10_dark_home_portrait.png) |

Hasil clone benar-benar berjalan sebagai aplikasi mandiri:

![Clone berjalan](docs/screenshots/05_clone_running.png)

> Tangkapan layar diambil dari emulator Android 12 (API 32). Yang ditampilkan adalah **Google Clock** (`com.google.android.deskclock`) yang di-clone menjadi `com.google.android.deskclock.kembar1` ("Clock (Kembar 1)") dan berjalan di prosesnya sendiri.

---

## ✨ Fitur

- **Daftar aplikasi terpasang** — semua aplikasi yang punya layar pembuka (launcher), diurutkan: aplikasi pengguna dulu lalu aplikasi bawaan, dengan ikon, versi, ukuran, dan info split APK.
- **Pencarian & filter** — cari berdasarkan nama/paket; filter *Semua*, *Belum dikembar*, *Sudah dikembar*.
- **Clone tanpa batas** — aplikasi yang sama bisa dikembar berkali-kali (`…kembar1`, `…kembar2`, …) dengan nama kustom (mis. "Jam Kantor").
- **Dukungan APK Bundle / split APK** — base APK + semua split (`config.*.apk`) ditulis ulang dan dipasang sekaligus (diuji dengan Google One: base + 3 split, dan Clock v9.3: base + 1 split).
- **Tab Kembaran** — daftar clone dengan status *Terpasang / Belum terpasang / Gagal dipasang / Berkas hilang*, aksi **Buka**, **Pasang**, dan **Hapus** (uninstall + bersihkan berkas).
- **Alur izin mulus** — jika izin "Instal aplikasi tak dikenal" belum ada, AppKembar membuka pengaturannya lalu otomatis melanjutkan pemasangan saat kamu kembali.
- **Umpan balik jelas** — progres pembuatan (menulis ulang manifest → menandatangani → menyimpan), snackbar hasil pemasangan dengan tombol *Buka*, dan pesan kesalahan yang ramah (mis. authority bentrok).
- **UI Material 3** — bahasa Indonesia, font Plus Jakarta Sans, ikon adaptif, grid responsif (1 kolom di HP, 3–4 kolom di layar lebar), dukungan mode gelap.

## 📱 Cara pakai

1. Buka **AppKembar** → tab **Aplikasi**.
2. Cari aplikasi yang mau dikembar, lalu ketuk **+ Kembar**.
3. Di lembar *Buat Kembaran*: ubah nama bila mau, cek paket & ukuran, lalu ketuk **Buat Kembaran**.
4. Jika diminta, aktifkan **Izinkan dari sumber ini** (instal aplikasi tak dikenal), lalu kembali — pemasangan berlanjut otomatis.
5. Di dialog sistem, ketuk **Install**. Jika **Google Play Protect** muncul (umum di HP dengan Play Store), ketuk **More details** lalu pilih **Install anyway** / **Install without scanning**.
6. Buka dari tombol **Buka** di snackbar, dari tab **Kembaran**, atau dari ikon barunya di layar utama.

> Clone adalah aplikasi terpisah dengan data sendiri. Login di clone tidak memengaruhi aplikasi asli (dan sebaliknya).

## ⚙️ Cara kerja

AppKembar adalah *repackaging cloner* murni di perangkat:

1. **Ambil APK sumber** — `ApplicationInfo.sourceDir` + `sourceDir.splitSourceDirs` (base + split).
2. **Tulis ulang `AndroidManifest.xml` biner (AXML)** — `engine/Axml.kt` + `engine/ManifestRewriter.kt`:
   - `package` diganti menjadi `<paket-asli>.kembarN`.
   - Nama class relatif (`.MainActivity`) diubah menjadi nama absolut paket **asli**, karena nama class di DEX tidak berubah.
   - `android:label` pada `<application>`, `<activity>`, `<activity-alias>` diganti nama clone.
   - `sharedUserId` dihapus (tanda tangan clone berbeda).
   - Semua kemunculan nama paket asli di string lain (authority `FileProvider`, nama izin, nama proses, task affinity, dll.) diganti dengan nama paket baru, dengan batas kata yang aman.
3. **Bangun ulang ZIP APK** — `engine/ZipRepackager.kt`: ganti manifest, buang tanda tangan v1 lama, pertahankan metode kompresi, dan jaga alignment entri `STORED` (`resources.arsc` 4 byte, library `.so` 16 KB) agar lolos verifikasi installer.
4. **Tanda tangani ulang** — `engine/ApkSigning.kt` memakai [apksig](https://maven.google.com/web/index.html?q=apksig#com.android.tools.build:apksig) (APK Signature Scheme v1 + v2 + v3) dengan kunci clone yang tertanam di aplikasi, sehingga update clone selalu bisa dipasang ulang.
5. **Pasang lewat `PackageInstaller`** — semua APK (base + split) ditulis ke satu sesi instalasi; hasil (`STATUS_PENDING_USER_ACTION`, `STATUS_SUCCESS`, `STATUS_FAILURE`) diterima `InstallResultReceiver`.
6. **Buka / hapus** — `getLaunchIntentForPackage` untuk membuka; `PackageInstaller.uninstall` untuk menghapus clone (plus menghapus berkas di `files/clones/<paket>`).

Struktur kode utama:

```
app/src/main/java/com/appkembar/cloner/
├── MainActivity.kt              # 2 tab (show/hide fragment), edge-to-edge, snackbar event
├── data/
│   ├── AppScanner.kt            # scan aplikasi launcher (ikon, versi, ukuran, APK path)
│   ├── CloneRecord.kt           # model data clone + JSON
│   ├── CloneRepo.kt             # StateFlow daftar clone, penomoran, event
│   └── CloneStore.kt            # persistensi files/clones.json
├── engine/
│   ├── Axml.kt                  # parser + serializer XML biner Android
│   ├── ManifestRewriter.kt      # aturan penulisan ulang manifest
│   ├── ZipRepackager.kt         # penulis ZIP dengan alignment
│   ├── ApkSigning.kt            # apksig v1/v2/v3
│   └── CloneEngine.kt           # orkestrasi: manifest → zip → sign
├── install/
│   ├── InstallManager.kt        # sesi PackageInstaller, launch, uninstall, pesan error
│   ├── InstallResultReceiver.kt
│   └── UninstallResultReceiver.kt
├── ui/
│   ├── AppsFragment.kt / AppsAdapter.kt
│   ├── CloneSheet.kt            # bottom sheet "Buat Kembaran"
│   ├── ClonesFragment.kt / ClonesAdapter.kt
│   └── AboutDialog.kt
└── util/Formats.kt
```

## ✅ Kompatibilitas & keterbatasan

Diuji di Android 12 (API 32) emulator x86_64 dengan APK Google (Clock, Google One — bundle 4 APK). Min SDK aplikasi 26 (Android 8.0), target SDK 35.

Yang perlu diketahui:

- **Tanda tangan berubah.** Clone ditandatangani kunci AppKembar, jadi login yang memeriksa sidik aplikasi (mis. Google Sign-In) bisa gagal. Aplikasi dengan verifikasi tanda tangan ketat atau proteksi anti-clone (PairIP, dll.) bisa menolak berjalan.
- **Tidak bisa update dari Play Store.** Pembaruan aplikasi asli tidak otomatis masuk ke clone.
- **Play Protect.** Di perangkat dengan Play Store, sideload APK bisa memunculkan dialog Play Protect; pilih *More details → Install anyway / Install without scanning*.
- **Izin "Instal aplikasi tak dikenal"** wajib diberikan ke AppKembar (aplikasi mengarahkan ke pengaturannya dan melanjutkan pemasangan otomatis).
- Beberapa aplikasi dengan `sharedUserId`, provider khusus, atau pengecekan nama paket di kode bisa gagal terpasang/berjalan — pesan error dari sistem diterjemahkan bila memungkinkan.
- Ikon dan nama clone diambil dari manifest APK; aplikasi dengan peluncur khusus/ikon adaptif tetap memakai resource aslinya.
- Ukuran APK hasil clone kira-kira sama dengan aslinya (ditambah beberapa KB untuk blok tanda tangan).

## 🛠️ Build

Prasyarat: JDK 17+ (dipakai JDK 21) dan Android SDK Platform 35 + Build-Tools 35.

```bat
:: dari folder AppKembar
gradlew.bat assembleDebug        :: APK debug  -> app\build\outputs\apk\debug\app-debug.apk
gradlew.bat assembleRelease      :: APK rilis  -> app\build\outputs\apk\release\app-release.apk
gradlew.bat testDebugUnitTest "-Dak.testApk=C:\path\ke\aplikasi.apk"
```

- APK rilis di folder `dist/` sudah ditandatangani dengan debug keystore agar langsung bisa dipasang (`adb install dist\AppKembar-1.0.0.apk`).
- `testDebugUnitTest` menjalankan uji engine end-to-end pada APK nyata (tulis ulang manifest → repack ZIP → sign → verifikasi dengan `ApkVerifier`). Tanpa `-Dak.testApk`, tes tersebut dilewati.

## 🧪 Bukti pengujian di emulator

- Clone **Google Clock v9.3** (1 split) → `com.google.android.deskclock.kembar1` terpasang, berjalan di proses sendiri, dan tombol **Buka** di AppKembar meluncurkannya.
- Clone **Google One** (base + 3 split: `config.en`, `config.mdpi`, `config.x86_64`) → terpasang dan menampilkan layar "Welcome to Google One".
- Clone kedua dari Clock dengan nama kustom **"Jam Kantor"** (`…kembar2`) → dialog pemasangan menampilkan nama kustom, berjalan, lalu dihapus lewat alur **Hapus** (dialog konfirmasi → uninstall sistem → daftar & paket bersih).
- Filter, pencarian, keadaan kosong, dialog Tentang, mode gelap, serta tata letak HP potret (720×1280 @320 dpi) dan lanskap (1280×720) diperiksa lewat tangkapan layar.
- `zipalign -c -P 16 4` dan `apksigner verify` (v1/v2/v3) lolos untuk APK hasil engine.

## 📄 Kredit

- Font **Plus Jakarta Sans** (SIL Open Font License).
- Ikon bergaya Material Design.
- Penandatanganan APK: `com.android.tools.build:apksig`.
