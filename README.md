# SplitScreenX: skrin terbahagi untuk Android Auto (Shizuku, tanpa root)

Dua app telefon dipaparkan serentak pada skrin kereta melalui Android Auto:

```
┌──────────────┬┬──────────────────────────────────┐
│              ││                                  │
│  Panel kecil ││          Panel besar             │
│  PETA        ║║          MEDIA                   │
│  (Google     ║║  (Fermata Auto, YouTube/ReVanced,│
│   Maps, Waze)││   NewPipe, VLC, Spotify, …)      │
│              ││                                  │
└──────────────┴┴──────────────────────────────────┘
                ▲ pembahagi: seret untuk ubah saiz, ketik untuk menu
```

* Saiz panel boleh diubah bebas dengan menyeret pembahagi. Ia snap pada 1/3, 1/2 dan 2/3, dalam julat 18–82%.
* Panel peta boleh diletak di kiri atau kanan. Setiap panel boleh dijadikan skrin penuh.
* Sentuhan diteruskan sebagai MotionEvent sebenar, jadi seret, tatal dan pinch-zoom (jika skrin kereta menyokong multi-touch) semuanya berfungsi.
* Papan kekunci boleh dipaparkan di skrin kereta, contohnya untuk carian dalam Maps.
* Butang Back kereta dihantar ke panel yang terakhir disentuh.
* Ada mod pratonton di telefon, jadi aliran penuh boleh diuji tanpa kereta.

---

## 1. Dapatan reverse-engineering (CarView v1.0.1 & AACast Doudou v2.0.1)

| Aspek | CarView Split Screen | AACast Doudou | **SplitScreenX** |
|---|---|---|---|
| Hos Android Auto | aauto-sdk `CarActivity` (CATEGORY_PROJECTION) | sama | sama |
| Keistimewaan | **Root** (`su`) + modul **Xposed/LSPosed** | **Root + LSPosed** (bridge dalam `system_server`) | **Shizuku** (uid shell, tanpa root) |
| Paparan maya | App sendiri `createVirtualDisplay(flags=PRESENTATION\|OWN_CONTENT_ONLY)` → *untrusted* | Sama, kemudian flag di-*patch* dalam system_server (TRUSTED, OWN_DISPLAY_GROUP, ALWAYS_UNLOCKED, OWN_FOCUS) | Dicipta oleh proses shell dengan flag **TRUSTED + OWN_DISPLAY_GROUP + ALWAYS_UNLOCKED + OWN_FOCUS terus**. Shell memegang `ADD_TRUSTED_DISPLAY`, jadi hook tidak diperlukan |
| Lancar app | `am start --display N` melalui `su` | `ActivityTaskManagerService` melalui reflection dalam system_server | `am start --display N` + **pindah task sedia ada** (`moveRootTaskToDisplay`) supaya lagu/navigasi tidak restart |
| Input | `input touchscreen tap/swipe` (kasar, tiada drag berterusan/pinch) + hook `injectInputEventToTarget` | `InputManagerService.injectInputEvent` dalam system_server | `InputManager(Global).injectInputEvent` sebagai shell (`INJECT_EVENTS`), MotionEvent penuh (oneway binder) |
| Skrin telefon mati | Hook `PhoneWindowManager.shouldDispatchInputWhenNonInteractive` | Sama | `OWN_DISPLAY_GROUP` + `ALWAYS_UNLOCKED` + ping `userActivity` setiap 15 s |
| Resize | `VirtualDisplay.resize` dengan debounce 80 ms | `ResizeCoordinator`: ditahan semasa drag, kemudian commit (60 ms) | Semasa drag hanya *fit-transform* bingkai (tanpa herotan); `resize()` sekali selepas lepas. DPI dikunci pada tinggi panel, jadi app **tidak direcreate** |
| Pemasangan AA | Hook `getInstallerPackageName` → `com.android.vending` | Sama | Guna **KingInstaller** (installer = `com.android.vending`) atau AA "Unknown sources" |

Kesimpulan: kedua-dua app rujukan memerlukan root dan LSPosed. Fungsi yang sama boleh dicapai dengan Shizuku kerana uid shell sudah memiliki kebenaran yang diperlukan (`ADD_TRUSTED_DISPLAY`, `ADD_ALWAYS_UNLOCKED_DISPLAY`, `INJECT_EVENTS`, `MANAGE_ACTIVITY_TASKS`, `INTERNAL_SYSTEM_WINDOW`). Teknik yang sama digunakan oleh `scrcpy --new-display`.

## 2. Seni bina

```
Android Auto (gearhead)
   │  bind CATEGORY_PROJECTION
   ▼
SplitCarService ─► SplitCarActivity ─► SplitLayout
                                         ├─ PaneView (peta)  : TextureView ─┐ Surface
                                         ├─ DividerView                      │
                                         └─ PaneView (media) : TextureView ─┤
                                                                            ▼  Binder (ISplitService)
                                   Shizuku UserService (uid 2000 / root): SplitUserService
                                     • DisplayManager.createVirtualDisplay(TRUSTED|OWN_GROUP|…)
                                     • am start --display / moveRootTaskToDisplay
                                     • InputManager.injectInputEvent(displayId)
                                     • IWindowManager.setDisplayImePolicy(LOCAL)
                                     • IPowerManager.userActivity(displayId)  (keep-awake)
```

| Fail | Peranan |
|---|---|
| `bridge/ISplitService.java` | Kontrak Binder, ditulis tangan (tanpa AIDL) |
| `bridge/SplitUserService.java` | Enjin keistimewaan: berjalan dalam proses Shizuku |
| `bridge/ShellBridge.java` | Klien: status Shizuku, kebenaran, bind/rebind servis |
| `ui/PaneView.java` | Satu panel: TextureView ↔ VirtualDisplay, pemetaan sentuhan, resize |
| `ui/SplitLayout.java` | Susun atur 2 panel, pembahagi, menu kawalan, pemilih app |
| `car/SplitCarActivity.java` | Hos dalam Android Auto |
| `MainActivity.java` | Tetapan di telefon, status, panduan dan log |
| `PreviewActivity.java` | Uji di telefon tanpa kereta |

## 3. Keperluan

* Android 10+ (API 29). Disyorkan **Android 13+** untuk paparan maya yang kekal hidup walaupun telefon terkunci (`ALWAYS_UNLOCKED`).
* [Shizuku](https://shizuku.rikka.app/) v13+, dimulakan melalui Wireless debugging (atau root).
* Android Auto (wayarles atau kabel).
* KingInstaller, *atau* "Unknown sources" diaktifkan dalam tetapan developer Android Auto.

## 4. Pemasangan

1. **Muat turun APK** dari tab *Releases* (pre-release `build-…`) atau *Actions → artifact* repo ini.
2. **Pasang guna KingInstaller** dan pilih installer `com.android.vending`. Tanpa langkah ini Android Auto tidak akan paparkan app.
3. **Shizuku:** Developer options → Wireless debugging → buka Shizuku → *Start*.
4. Buka **SplitScreenX** di telefon → *Beri kebenaran* → semak status **✓ Sedia**.
5. Pilih app untuk *Panel peta* dan *Panel media*, kemudian tekan *Pratonton di telefon* untuk uji.
6. Android Auto → *Customize launcher* → tandakan **SplitScreenX**.
7. Dalam kereta, buka SplitScreenX dari launcher AA.

> **Developer options & app bank:** Shizuku (mod tanpa root) memerlukan Wireless debugging untuk dimulakan. Pada banyak peranti, Shizuku terus berjalan selepas Developer options dimatikan, sehingga telefon reboot. Tingkah laku ini berbeza ikut vendor/ROM, jadi uji pada peranti anda sendiri. Langkah KingInstaller pula tidak memerlukan Developer options.

## 5. Penggunaan dalam kereta

| Tindakan | Cara |
|---|---|
| Ubah saiz | Seret pembahagi (snap 1/3, 1/2, 2/3) |
| Menu | Ketik pembahagi |
| Back dalam app | Butang Back kereta (ke panel terakhir disentuh) atau Menu → ◀ Back |
| Tukar app | Menu → ⇄ Tukar app |
| App tertutup / hilang | Panel akan papar "Buka semula" secara automatik |
| Skrin penuh satu panel | Menu → ⛶ Skrin penuh; tekan **⧉ Pisah** untuk kembali |
| Tukar sisi peta | Menu → ⇆ Tukar kiri/kanan |

## 6. Bina sendiri

GitHub Actions (`.github/workflows/build.yml`) membina `assembleRelease` setiap push, kemudian memuat naik artifact dan pre-release.

Secara lokal (Android SDK + JDK 17):

```bash
./gradlew assembleRelease
# output: app/build/outputs/apk/release/SplitScreenX-1.0.0-release.apk
```

* `aauto.aar` (SDK Android Auto tidak rasmi) **tidak disimpan dalam repo**. Ia dimuat turun semasa build dari projek Fermata (commit dipin) dan disahkan dengan SHA-256 (`app/aauto.gradle`).
* **Kunci tandatangan:** `app/sideload.jks` ialah kunci awam "sideload" supaya kemas kini boleh dipasang di atas versi lama. Untuk kunci peribadi, tetapkan repo secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, atau sediakan `keystore.properties` secara lokal.

## 7. Audit v1.1.0: isu yang ditemui & dibetulkan

| # | Kategori | Isu dalam v1.0.0 | Kesan | Pembetulan v1.1.0 |
|---|---|---|---|---|
| 1 | Gagal buka | `AUTO_FORCE` force-stop app jika tidak muncul dalam 2.5 s, termasuk ketika app cuma *lambat cold-start* | YouTube/Maps "restart sendiri" atau gagal dibuka pada telefon perlahan | Tunggu sehingga 7 s. Force-stop **hanya** jika task app sebenarnya berada di paparan lain |
| 2 | Gagal buka / hang | Satu thread binder dikongsi kedua-dua panel | Panel kedua tersekat ("Membuka…") selagi panel pertama sedang dilancar | Executor berasingan untuk setiap panel |
| 3 | Gagal buka | Tukar app ketika app lain masih dibuka → permintaan diabaikan senyap | App lama kekal, pilihan pengguna hilang | Permintaan disimpan dan dilancar selepas launch semasa selesai |
| 4 | Glitch (Android 10–12) | Paparan `PUBLIC` tanpa `ALWAYS_UNLOCKED` | SystemUI paparkan jam keyguard di atas panel bila telefon terkunci | API < 33: paparan *private* + cubaan `CAN_SHOW_WITH_INSECURE_KEYGUARD` |
| 5 | Jank / beku | Panel tersembunyi (skrin penuh) masih menerima bingkai | Buffer tidak dipulangkan, boleh sekat producer virtual display | Surface dicabut semasa panel tersembunyi, dipasang semula bila dipaparkan |
| 6 | Tersangkut | Bind Shizuku tidak menjawab (selepas Shizuku restart) | Status "Menyambung…" selama-lamanya | Watchdog 12 s, kemudian unbind/rebind automatik |
| 7 | Crash | Exception dalam UI kita semasa lifecycle CarActivity | AA tutup projection ("app telah berhenti") | Semua panggilan lifecycle dilindungi. Jika init gagal, ralat dipaparkan di skrin kereta |
| 8 | Diagnosis | Log hanya dalam memori | Crash dalam kereta tidak dapat dianalisis | Log berterusan dalam fail + pengendali crash + log bridge (proses Shizuku) |
| 9 | Hidden API | Bergantung pada app_process tanpa penguatkuasaan | ROM tertentu (ketat) boleh menyekat reflection | `HiddenApiBypass` dalam proses bridge |
| 10 | Disembunyi oleh AA | AA menyemak *install source* (rujukan CarView memalsukan installer, initiating, installing, packageSource=STORE, updateOwner) | App tidak muncul di launcher AA | Diagnostik semua medan + butang **"Pasang semula sebagai Play Store"** melalui Shizuku (`pm install -i com.android.vending`, package source STORE jika disokong) |
| 11 | Sentuhan | Sampel `MOVE` sejarah dibuang | Pan peta / tatal kurang licin | Sampel sejarah dihantar (`addBatch`) |
| 12 | Thread-safety | Inisialisasi reflection input tidak disegerakkan | Race jarang pada binder thread | `synchronized` |

`--update-ownership` sengaja **tidak** digunakan. Pilihan itu menjadikan "Play Store" pemilik kemas kini, dan sideload seterusnya boleh disekat.

### v1.2.0: peta Waze kosong & video YT Auto tidak keluar (audio sahaja)

**Punca:** Android Auto menghidupkan *car mode* (`UI_MODE_TYPE_CAR`) pada telefon. App yang ada sokongan Android Auto, seperti **Waze** dan **YT Auto**, membaca status ini lalu menukar UI telefon mereka kepada mod "companion":
* Waze memaparkan senarai arahan/laporan tanpa peta, kerana peta dijangka dipaparkan di skrin AA Waze sendiri.
* YT Auto memaparkan kawalan player tanpa video, kerana video dijangka dipaparkan dalam app AA YT Auto sendiri.

**Pembetulan:**
* Tetapan baharu **"Sembunyikan car mode"** (lalai ON). Sebelum app dilancarkan ke panel, bridge mematikan car mode melalui Shizuku (`cmd uimode car no`, dengan fallback `IUiModeManager`). Togol juga ada dalam menu kereta.
* Car mode **tidak** dihidupkan semula oleh shell. Car mode yang diaktifkan oleh shell akan kekal walaupun selepas AA diputuskan, jadi Android Auto sendiri yang memulihkannya pada sambungan seterusnya.
* Pengaman: jika AA memulakan semula SplitScreenX dalam masa 20 saat selepas car mode dimatikan, ciri ini dimatikan secara automatik untuk mengelakkan gelung.
* **🧪 Uji video** (menu → panel): `TestPatternActivity` melukis jalur warna bergerak dalam SurfaceView, iaitu jenis lapisan yang sama digunakan oleh pemain video dan peta GL. Jika jalur bergerak, pipeline panel berfungsi, dan sebarang masalah video datang daripada app itu sendiri.
* App kita sendiri tidak akan sesekali di-force-stop atau dipindahkan oleh logik launch.

### v1.3.0: haba telefon, pemasangan & kebergantungan Shizuku

| Isu | Punca sebenar | Pembetulan |
|---|---|---|
| Telefon panas | **Bug:** keep-awake menghantar `userActivity` ke kumpulan paparan **utama** pada Android 10–11, dan bila paparan jatuh ke flag sandaran tanpa `OWN_DISPLAY_GROUP`. Skrin telefon kekal hidup sepanjang perjalanan | Keep-awake hanya untuk paparan yang ada kumpulan sendiri (Android 12+). Kumpulan utama tidak disentuh lagi |
| Telefon panas | Paparan maya render pada 60 Hz, sedangkan AA biasanya stream ~30 fps | Mod prestasi: **Jimat** (30 Hz, 75%), **Seimbang** (30 Hz, lalai), **Maksimum**. Had 30 Hz melalui `VirtualDisplayConfig.setRequestedRefreshRate` (Android 14+) |
| Telefon panas | Polling task setiap 2.5 s mengimbas semua task sistem | 5 s, dan hanya task paparan sendiri (`getAllRootTaskInfosOnDisplay`) |
| Proses latar | Bridge Shizuku hidup selagi proses app hidup | Kiraan pengguna (`acquire/release`): bridge berhenti sendiri 30 s selepas tiada skrin menggunakannya |
| AA tak nampak app selepas pasang biasa | Installer = file manager | Gesaan automatik "Betulkan sekarang". **Kemas kini dari fail APK** dipasang melalui Shizuku sebagai Play Store, jadi KingInstaller tidak diperlukan lagi untuk update |

**Kenapa app tidak boleh berjalan tanpa Shizuku langsung:** Android hanya membenarkan app biasa mencipta paparan maya *untrusted*. Di situ, app lain tidak boleh dilancarkan (`isCallerAllowedToLaunchOnDisplay` memerlukan `INTERNAL_SYSTEM_WINDOW` atau `FLAG_ALLOW_EMBEDDED`), dan suntikan sentuhan ke app lain memerlukan `INJECT_EVENTS`. Sebab itulah CarView dan AACast memerlukan root. Shizuku perlu **berjalan semasa digunakan sahaja**. Proses pelayan Shizuku sendiri hampir tidak menggunakan CPU.

### v1.4.0: punca sebenar Waze tanpa peta / YT Auto tanpa video

Log daripada peranti sebenar (Xiaomi 24122RKC7G, Android 16) menunjukkan car mode **tidak** aktif semasa Android Auto bersambung. Ciri v1.2.0 tidak pernah dicetuskan, jadi hipotesis car mode adalah salah. Punca sebenar:
* Sejak akhir 2025, app Waze di telefon dan sesi Waze dalam Android Auto dipautkan. Bila AA bersambung, UI telefon menjadi "companion" (arahan + Next turns/Reports ahead + ETA) dan peta dilukis dalam sesi AA Waze.
* YT Auto (`dev.begati.youtubeauto`) juga app Android Auto. UI telefonnya ialah pengawal, dan video dipaparkan dalam skrin AA miliknya.
* Kedua-dua app mengesan sambungan melalui Android Auto (`androidx.car.app.connection`), dan ini **tidak boleh dipintas** tanpa root dalam pengguna yang sama.

**Penyelesaian: klon app dalam profil lain.** Provider Android Auto hanya wujud dalam pengguna utama, jadi klon dalam **Xiaomi Dual apps** (pengguna 999) atau **profil kerja** (Shelter/Island) tidak nampak AA dan kekal dalam mod telefon biasa.
* Bridge menyenaraikan app semua pengguna/profil (`pm list users` + `cmd package query-activities --user N`).
* Pemilih app memaparkan klon bertanda `[Dual apps]` / `[Profil #N]`. Klon disenaraikan dahulu untuk app peta/media yang disyorkan.
* Pelancaran guna `am start --user N --display D`. Carian task sedia ada kini menyemak `userId`, supaya Waze utama (mod companion) tidak tersalah dipindahkan ke panel.
* Crash proses bridge disimpan ke `/data/local/tmp` dan dilaporkan dalam Log bridge pada permulaan seterusnya.

### v1.5.0: audit penuh, keserasian, prestasi & dwibahasa

**Isu berulang yang ditemui:**
* Kitar hayat async: callback lewat, paparan yatim, sambungan basi.
* Kerja berulang yang tidak perlu: polling, reflection, muat semula senarai app.
* Rentetan BM yang di-hardcode dalam 9 fail, termasuk dalam bridge.

| # | Kategori | Isu | Pembetulan |
|---|---|---|---|
| 1 | Bug | `release()` membuang `onDisplayCreated` yang menunggu, menyebabkan paparan yatim (app terus berjalan tanpa paparan) | Hanya pemasa sendiri dibuang. Paparan yatim sentiasa dilepaskan |
| 2 | Bug | Sentuhan "tersangkut" bila overlay muncul, resize bermula, atau panel disembunyi semasa jari masih menyentuh | `ACTION_CANCEL` disuntik. Gerak isyarat separuh jalan tidak dihantar |
| 3 | Keserasian | Tiada susunan potret | Auto atas/bawah bila skrin menegak (head unit menegak, tablet, telefon). Pembahagi melintang |
| 4 | Bug | DPI berubah bila pembahagi diseret dalam susunan atas/bawah, jadi app di-recreate | DPI dari paksi silang yang stabil (`setDensityReference`) |
| 5 | Keserasian | Tetingkap terapung Samsung/Xiaomi kekal kecil selepas dipindah ke panel | `setTaskWindowingMode(FULLSCREEN)` selepas pindah |
| 6 | Keserasian | Task boleh dicuri dari skrin luar foldable / DeX | Pindah hanya dari paparan utama (0) |
| 7 | Keserasian | Pratonton dikunci landskap; MainActivity terlalu lebar pada tablet | Pratonton ikut putaran; kolum maks 720dp |
| 8 | Prestasi | Array baru untuk setiap event sentuhan | Objek digunakan semula (tiada GC churn) |
| 9 | Prestasi | Latar hitam di belakang TextureView legap (overdraw setiap bingkai) | Dibuang |
| 10 | Prestasi | Polling ketika panel tersembunyi; reflection dicari setiap poll; `waitForTop` 150 ms | Langkau bila tersembunyi; cache `Field`; 250 ms |
| 11 | Prestasi | Pemilih app memuat ikon + memanggil bridge setiap kali dibuka | Cache 2 minit |
| 12 | Haba | Tiada kesedaran thermal | Status thermal dipantau. Mod Jimat dipakai automatik bila `THERMAL_STATUS_MODERATE`+ |
| 13 | UX | Notifikasi bridge pada setiap `evaluate()` (overlay berkelip); status palsu "Shizuku terlalu lama" semasa mula | Notifikasi hanya bila status berubah; semakan versi dibetulkan |
| 14 | Kebolehpercayaan | `exec` timeout 60 s untuk semua arahan | `am start` 15 s, umum 20 s, `pm install` 180 s |
| 15 | Kebolehpercayaan | Aktiviti app yang ditukar nama selepas kemas kini app gagal dibuka | Fallback ke entri launcher pakej |
| 16 | Kualiti | Logik `pm install` diduplikasi | Disatukan (`pmInstallAsStore`) |
| 17 | i18n | UI hanya BM | **Dwibahasa BM/English**: `values` (EN) + `values-ms` (BM), 142 rentetan. Pilihan Auto / BM / EN dalam app, dan `localeConfig` untuk tetapan bahasa per-app Android 13+ |

### v1.5.1: "Kemas kini dari fail APK" menyebabkan app tertutup tanpa dikemas kini

**Punca:** apabila Android menggantikan app, proses app dibunuh. Shizuku (`daemon(false)`) kemudian turut membunuh bridge, dan `pm install` sedang berjalan *di dalam* bridge. Jika pemasangan belum sampai ke commit, ia terbantut senyap: app nampak "crash" dan versi kekal. Selain itu, jika HyperOS membunuh app semasa pemilih fail dibuka, keputusan pemilih hilang kerana bridge belum bersambung.

**Pembetulan:**
* **Pemasang terpisah.** Bridge menyalin APK ke `/data/local/tmp`, kemudian melancarkan skrip dalam sesi sendiri (`setsid`, I/O ke `/dev/null`). OK hanya dipulangkan selepas skrip mengesahkan ia berjalan. Skrip mencuba varian flag `pm install`, menulis log, membersihkan fail sementara, dan **membuka semula app** selepas berjaya.
* Diuji pada JVM/shell dengan `pm`/`am` palsu: 8 senario (dash & bash), termasuk bridge dan kumpulan prosesnya dibunuh serta-merta. Pemasang tetap selesai dan app dibuka semula.
* App menerangkan bahawa ia akan tertutup dan dibuka semula sendiri. Selepas dibuka semula, log pemasang dibaca untuk paparkan **berjaya** atau **output kegagalan sebenar**.
* Pilihan APK disimpan jika bridge belum bersambung, dan diproses sebaik bridge sedia.
* APK versi lebih lama ditolak lebih awal dengan mesej jelas, kerana Android tidak membenarkan turun versi.
* "Pasang semula sebagai Play Store" menggunakan pemasang terpisah yang sama.

### v1.5.2: ujian di kereta dengan klon Dual apps

* **YT Auto: punca disahkan oleh app itu sendiri.** Ia memaparkan *"Video saved: it plays when you open YT Auto in the car"*. UI telefonnya hanyalah alat kawalan, dan video hanya dimainkan dalam skrin Android Auto miliknya. Ini tidak boleh dibetulkan dari pihak kita, walaupun dengan klon. YT Auto kini ditanda `⚠ video hanya di skrin AA app itu` dalam pemilih panel media. Gunakan YouTube/ReVanced, NewPipe, LibreTube, SmartTube, VLC atau Fermata.
* **Panel terlalu sempit:** log menunjukkan panel peta 377 px @ 235 dpi = 257 dp, di bawah syarat Android CDD (*smallest width* ≥ 320 dp untuk telefon). DPI kini dihadkan supaya setiap panel ≥ 320 dp (contoh: 377 px → 188 dpi = 320×600 dp). Bila panel disempitkan bawah 320 dp, densiti diturunkan sekali selepas seret tamat. Bila panel dilebarkan semula, densiti tidak dinaikkan, untuk elak app di-recreate berulang kali.
* **Diagnostik:** log pelancaran kini merekod pengguna sasaran dan pengguna sebenar task di paparan (`user=999 -> OK:started:u999`), untuk membuktikan klon benar-benar dilancarkan. Saiz panel juga dilog dalam dp.

### v1.5.3: lag & haba dalam pratonton

| Punca | Pembetulan |
|---|---|
| Mod "Seimbang" mengehadkan paparan maya pada **30 Hz** tetap. Ia sesuai untuk stream AA, tetapi nampak tersekat dalam pratonton pada skrin telefon 120 Hz | Kadar bingkai **ikut skrin hos**. Pratonton: kadar skrin telefon, maksimum 60. Kereta: kadar yang dilaporkan Android Auto melalui `CarActivity.onFrameRateChange` (dilog), lalai 30. Kadar dihantar ke bridge (bit 8–15 opsyen, protokol 7) |
| **TextureView**: setiap bingkai panel disalin sebagai tekstur ke dalam window app, kemudian dikomposit sekali lagi (kerja GPU berganda, +1 bingkai kependaman) | **Render pantas (SurfaceView)**: buffer paparan maya dikomposit terus oleh SurfaceFlinger (boleh guna overlay HWC) tanpa salinan. Lalai ON untuk pratonton. Untuk kereta, pilihan eksperimen (matikan jika panel hitam). Kekangan: bucu panel tidak bulat, dan semasa seret pembahagi bingkai diregang dan bukan *fit* |

### v1.6.0: Simulasi kereta dalam telefon

Kad "4. Uji tanpa kereta" → **🚗 Simulasi kereta** → pilih profil skrin:

| Profil | Contoh |
|---|---|
| 800×480 @160dpi | head unit kecil / lama |
| 1280×720 @240dpi | paling biasa (hampir sama dengan kereta penguji) |
| 1920×720 @240dpi | ultra-lebar |
| 1920×1080 @320dpi | Full HD besar |
| 720×1280 @240dpi | skrin menegak |

* `CarSimLayout`: susun atur dibentang pada **piksel dan densiti kereta** (konteks konfigurasi `densityDpi`), dengan **rel Android Auto** di kanan (atau di bawah untuk potret). Keseluruhan "skrin kereta" diskala dan dipusatkan pada telefon. Penskalaan view turut memetakan sentuhan kembali ke piksel kereta.
* Panel guna laluan kereta (`car=true`): **30 fps** seperti stream AA, dan render standard (TextureView), kerana penskalaan view pada SurfaceView tidak boleh dipercayai pada semua versi.
* **Had:** sambungan Android Auto tidak disimulasikan. App yang mengesan AA (mod companion Waze, YT Auto) berkelakuan seperti tiada kereta. Untuk itu, gunakan kereta atau **Desktop Head Unit (DHU)**.

### v1.6.1: lag peta direplikasi dalam simulasi & dibetulkan

Log simulasi menunjukkan `fps=30 std`, iaitu keadaan yang sama seperti dalam kereta, dan lag yang sama berlaku. Simulasi mereplikasi masalah sebenar.

* **Punca:** sumber 30 Hz (paparan maya) disampel oleh penerima 30 Hz yang tidak segerak (window → paparan projeksi → encoder AA). Fasa hanyut menyebabkan bingkai berulang lalu terlangkau (tersentak). App juga memproses sentuhan hanya setiap 33 ms.
* **Pembetulan:** mod **Seimbang = 60 Hz** juga dalam kereta, iaitu 2× kadar sampel encoder, jadi setiap sampel mendapat bingkai baharu (≤ 16 ms). **Jimat** = 30 Hz / 75%. **Maksimum** = 60 Hz / resolusi 125%. Mod Jimat automatik bila panas masih aktif.
* **Meter FPS** (tetapan → "Tunjuk fps sebenar"): label `diterima / diminta fps` pada setiap panel (mod standard), dan purata dilog setiap 30 s. Log paparan turut merekod `aa=<fps>` yang dilaporkan Android Auto.

### v1.6.2: diagnostik Waze "senarai belokan, tiada peta"

Waze di panel kecil memaparkan senarai **NEXT TURNS / REPORTS AHEAD** dan bukan peta. Google Maps pada panel yang sama memaparkan peta. Punca belum disahkan.

* **Hipotesis A:** Waze bertukar ke paparan senarai apabila ia mengesan sambungan Android Auto (klon pengguna lain tetap berkongsi sambungan AA telefon). Jika benar, simulasi kereta tanpa AA sepatutnya memaparkan **peta**.
* **Hipotesis B:** Waze memaparkan senarai pada paparan sekunder/maya atau pada saiz panel tertentu, tanpa mengira AA. Jika benar, simulasi juga memaparkan **senarai**.
* **Diagnostik baharu:** log `Pane N: top activity <komponen> <user>` setiap kali skrin teratas dalam panel berubah. Log ini menunjukkan sama ada senarai itu activity berasingan atau sebahagian peta utama Waze.
* **Pilihan eksperimen:** "Paparan panel peribadi" mencipta paparan maya tanpa `PUBLIC`, jadi app lain tidak dapat mengesannya melalui `DisplayManager`. Pilihan ini lalai OFF dan berkuat kuasa selepas panel dibuka semula.
* Protokol bridge dinaikkan ke 8 (transaksi baharu `topActivity`). Bridge lama dimulakan semula secara automatik.

### v2.0.0: punca sebenar kegagalan & rebuild panel media "native"

**Dapatan seni bina** (dari `aauto.aar` dan dokumentasi Car App Library):

| Jenis app | Cara ia muncul di skrin kereta | Boleh dihoskan oleh app pihak ketiga? |
|---|---|---|
| Fermata Auto, YT Auto (aauto-sdk `CarActivity`) | UI kereta app itu sendiri. Kod hos dimuat **dari APK Android Auto** (`DynamicApiFactory.newCarActivityServiceProxy` melalui `createPackageContext`) | Tidak. Ia protokol peribadi gearhead |
| Waze dan app Car App Library | Templat + peta dilukis pada Surface hos | Tidak. `HostValidator` hanya menerima hos yang diluluskan (tandatangan) atau pemegang `TEMPLATE_RENDERER` |
| SplitScreenX v1.x | Setiap panel menjalankan **UI telefon** app lain pada paparan maya | Ya, tetapi ia UI telefon, bukan UI kereta |

Kesimpulan: masalah YT Auto (video hanya dalam UI keretanya sendiri) dan Waze (UI telefon bertukar kepada senarai) berpunca daripada model "UI telefon dalam paparan maya". Model ini juga digunakan oleh app rujukan CarView dan AACast. Android Auto hanya memaparkan satu app projection pada satu masa. Tiada API untuk meletakkan UI kereta dua app pihak ketiga bersebelahan.

**Rebuild v2.0:** pilihan baharu **▶ YouTube / Web** untuk mana-mana panel (lalai untuk panel media pada pemasangan baharu):
* WebView dilukis terus oleh `SplitCarActivity` dalam tetingkap Android Auto, sama seperti Fermata dan YT Auto. Tiada paparan maya, tiada suntikan sentuhan, tiada Shizuku untuk panel ini.
* Kawalan: ◀ kembali, ⌂ YouTube, ⟳ muat semula. Butang fullscreen YouTube memenuhkan panel.
* Remote telefon: medan "Buka di kereta" dalam kad App, atau **Share → SplitScreenX** dari app YouTube.
* Link `intent:` / `vnd.youtube:` disekat supaya tiada app terbuka di telefon. Renderer yang crash dicipta semula tanpa menjatuhkan sesi Android Auto.
* Had: Google menyekat log masuk OAuth dalam WebView terbenam (`disallowed_useragent`), jadi YouTube dimainkan tanpa akaun.
* Panel peta kekal menggunakan paparan maya kerana tiada cara untuk menghoskan UI kereta app peta. Google Maps berfungsi. Waze masih dalam diagnostik (v1.6.2).

### v2.1.0: Waze — bukti baharu & cubaan pembetulan

Bukti dari ujian kereta 04/12:
* `Pane 0: top activity com.waze/.MainActivity` untuk Waze utama (user 0) dan klon (user 999). Senarai "NEXT TURNS / REPORTS AHEAD" ialah keadaan **dalam** activity utama Waze, bukan skrin berasingan.
* Google Maps (user 0) pada panel, saiz dan paparan yang sama memaparkan peta dan navigasi berfungsi. Jadi paparan maya, saiz 320 dp dan suntikan sentuhan tidak menghalang app peta.
* Laporan pengguna Waze: pada telefon, senarai belokan dibuka dengan mengetik bar arahan di atas. Seorang pengguna CarPlay melaporkan telefon memaparkan "Reports Ahead" semasa CarPlay aktif. Hipotesis terkuat ialah Waze menukar UI telefon apabila ia nampak sambungan kereta. Hipotesis ini **belum disahkan**.

Perubahan:
* Bridge (protokol 9) `carConnection(user)`: membaca provider `androidx.car.app.connection` (`CarConnectionState`: 0 = tiada, 2 = projection) bagi setiap pengguna Android, dan menyemak sama ada Android Auto dipasang dalam profil itu. Dilog automatik sekali bagi setiap sesi kereta: `Android Auto connection seen by apps of user N: state=… aa=…`.
* Butang **"Klon & Android Auto"** dalam kad App: memaparkan keadaan pengguna utama berbanding profil klon. Butang ini boleh membuang atau memulihkan Android Auto **dalam profil klon sahaja** (`pm uninstall -k --user N` / `pm install-existing --user N`; ditolak untuk user 0).

### v2.2.0: "Hantar ke kereta" & alat kawalan telefon (idea dari DuoDash Remote)

1. **Tile Quick Settings "Hantar ke kereta"**
   * Buka app di telefon (YouTube, Waze, pelayar…), tarik turun Quick Settings, dan tekan tile.
   * App yang sedang dipaparkan dipindah ke panel kereta bersama task sedia ada, jadi video dan laluan yang sama kekal. App navigasi (senarai `NAV_PACKAGES`) masuk panel peta; yang lain masuk panel media.
   * Jika skrin kereta belum dibuka, pilihan disimpan untuk pemanduan seterusnya.
   * Bridge (protokol 10) `tasksOn(display)` menyenaraikan root task paparan telefon (komponen, user, visible, activityType). Skrin utama, recents, SystemUI, Android Auto dan SplitScreenX sendiri diabaikan.
   * `collapsePanels()` (`cmd statusbar collapse`) menutup shade selepas hantar.
   * Pada Android 13+, tile boleh ditambah terus dari app (`StatusBarManager.requestAddTileService`).
2. **Alat kawalan kereta (`RemoteActivity`) untuk penumpang**
   * Lukisan susun atur skrin kereta: tekan panel untuk pilih app; seret bar putih untuk ubah saiz (melekat pada 1/3, 1/2, 2/3).
   * Butang: tukar sisi, Peta 1/3, 50/50, Peta 2/3, dan setiap panel ada Back / Buka semula / Skrin penuh / Tukar app.
   * "Buka di kereta" untuk panel YouTube/Web, dan "Hantar app terakhir digunakan".
   * Ketika skrin kereta aktif, perubahan terus dipakai. `SplitLayout.live()` memberi pendaftaran dalam proses; Android Auto menjalankan CarActivity dalam proses app yang sama. Jika tidak aktif, perubahan disimpan.
   * Tekan lama tile untuk membuka skrin ini (`QS_TILE_PREFERENCES`).
3. **Pembetulan crash**: `IllegalStateException: Not an attached client` dari `Shizuku.checkSelfPermission()` dalam `App.onCreate` (log lapangan). Panggilan Shizuku kini ditangkap dan dicuba semula dengan backoff (1.5 s → 30 s).

Had: pemindahan task bergantung pada app itu sendiri. Waze masih memaparkan senarai belokan jika ia nampak sambungan Android Auto (lihat v2.1.0).

### v2.4.0-stable: kestabilan

Dibina atas v2.2.0. Tidak berkaitan dengan branch eksperimen 2.4.x / 3.x / 4.x. `versionCode` 26 supaya boleh dipasang di atas 3.3.0 (25).

* **Haba semasa memandu:** sebelum ini status haba hanya dibaca semasa panel dibuka. Kini setiap panel app menyemaknya setiap 5 s dan menurunkan resolusi ke 75% sekali bagi setiap sesi (idea dari branch 2.3.0). Saiz dalam dp kekal, tetapi densiti berubah, jadi sesetengah app mungkin memuat semula skrinnya sekali. Kadar 60 Hz hanya berubah bila panel dibuka semula. Panel YouTube/Web tidak terlibat.
* **Bug:** semakan "app tertutup" berhenti selepas panel bertukar dari YouTube/Web ke app biasa, jadi butang "Buka semula" tidak muncul.
* **Kad "Sedia untuk memandu?"** di bahagian atas app: Shizuku, Android Auto, app setiap panel, suhu, dan panduan selepas telefon dimulakan semula. Tile memaparkan "Shizuku tidak aktif" bila perlu.
* **Ujian unit** (`app/src/test`) untuk saiz panel, pembahagi, dasar haba, pemilihan app "Hantar ke kereta" dan sela cuba semula Shizuku. CI menjalankannya sebelum membina APK. Lapisan Android (paparan maya, Shizuku, Android Auto) masih perlu diuji pada telefon dan kereta.

## 8. Had yang diketahui (jujur)

| Isu | Sebab | Mitigasi |
|---|---|---|
| Sesetengah app enggan di paparan kedua (contoh: DRM/`FLAG_SECURE` → skrin hitam untuk Netflix) | Dasar app sendiri | Guna app alternatif (NewPipe/ReVanced/Fermata) |
| App yang sudah terbuka di telefon tidak berpindah | Launch mode `singleTask` / vendor ROM | Tetapan "Pindahkan app…" + "Paksa mula semula", atau Menu → ⟲ Paksa mula |
| Panel hitam bila telefon terkunci (Android 10–12) | Flag `ALWAYS_UNLOCKED`/`OWN_DISPLAY_GROUP` hanya ada pada API 31/33+ | Biarkan telefon tidak berkunci, atau guna Android 13+ |
| Shizuku hilang selepas reboot | Reka bentuk Shizuku (mod adb) | Mulakan semula Shizuku |
| AA versi baharu menyekat app projection pihak ketiga | Polisi Google. Rujukan CarView juga memaksa *allow-check* dalaman gearhead melalui LSPosed, sesuatu yang tidak boleh dibuat tanpa root | "Pasang semula sebagai Play Store", atau aktifkan **Unknown sources** dalam tetapan developer AA |
| Multi-touch / pinch | Bergantung pada skrin kereta (kebanyakannya single-touch) | Guna butang zoom dalam app peta |

## 9. Penafian

* SplitScreenX **tidak mengenakan sebarang had kelajuan atau sekatan pemanduan** pada kandungan panel. Paparan video bertujuan untuk penumpang.
* Pengguna/pemandu menanggung sepenuhnya risiko dan tanggungjawab penggunaan semasa kenderaan bergerak, termasuk pematuhan undang-undang jalan raya. Penafian ini dipaparkan sekali sahaja semasa app pertama kali dibuka.
* App ini memintas sekatan Android Auto untuk kegunaan peribadi. Ia bukan produk Google dan tiada kaitan dengan Google.
* `aauto-sdk` ialah SDK Google tidak rasmi (asalnya diedarkan oleh projek komuniti, kemudian ditarik balik atas permintaan Google). Ia tidak diedarkan semula dalam repo ini.
