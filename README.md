# SplitScreenX 4.0 · RC4

SplitScreenX memaparkan navigasi Vela di kiri dan media di kanan dalam satu paparan Android Auto. Sasaran ujian ialah Honda Civic RS 2025. **Versi aktif ialah standalone tanpa Shizuku atau root.** Vela sudah disepadukan dalam aplikasi.

**Pembangunan seterusnya bermula daripada HEAD terkini `splitx-4.0-integrated`.** [RC4 · 72cc51e](https://github.com/mizi709/SplitScreenx/commit/72cc51e1e8490e4fb386341551c82572c06e022a) ialah titik rujukan untuk ujian regresi. Baca [AGENTS.md](AGENTS.md) dan [CLAUDE.md](CLAUDE.md) sebelum mengubah kod.

## Cara menguji RC4

| Perkara | RC4 Compact ARM64 |
| --- | --- |
| Versi | `4.0.0-rc4` · versionCode `43` |
| Package | `com.splitscreenx.auto.rc` |
| Peranti | Android 10+ · `arm64-v8a` |
| Saiz APK ujian | 50.67 MiB |
| Paparan landskap Vela | ⅓ peta kiri · ⅔ media kanan, selepas ruang pembahagi ditolak |
| Media | YT Auto dipasang berasingan atau pilih YouTube Web dalam aplikasi |

**Uji video ketika kereta diparkir sahaja.** Hentikan video sebelum memandu. Butang pengesahan parkir bergantung pada pengguna. RC4 belum disahkan pada head unit Civic.

1. Semak **Before You Drive** untuk status lokasi, Android Auto, suhu, WebView dan YT Auto. Benarkan lokasi tepat untuk navigasi.
2. Buka **Maps · Choose route**, pilih destinasi dan mulakan navigasi. Cuba **Test on phone** dahulu.
3. Pada panel kanan, pilih YT Auto atau **YouTube Web**. Jika YT Auto memaparkan skrin hitam, ketik pembahagi untuk menghentikan sesi dan pilih YouTube Web secara manual.
4. Sambungkan Android Auto ketika parkir. Pastikan jalan, arahan navigasi dan video bergerak kelihatan serentak. Uji pause, resume dan reconnect.
5. Jika gagal, simpan **Session log**, hasil **Check car panels · parked only**, model telefon serta versi Android, Android Auto, WebView dan YT Auto. Padam lokasi peribadi sebelum berkongsi log.

RC4 menggunakan sijil ujian sementara. Semak sijil sebelum memasang kemas kini. Jika tandatangan berbeza, semak keperluan pemasangan semula. Uninstall memadam data aplikasi.

## Perubahan dan had ujian

- RC4 mengekalkan tempoh 45 saat untuk fasa `create` YT Auto semasa resize. Gangguan sementara boleh mencetuskan sehingga dua cubaan semula automatik bagi setiap panel. Penolakan keselamatan tidak dicuba semula secara automatik.
- Thermal listener disokong semakan setiap 5 saat semasa sesi aktif. Skala YT Auto dikekalkan sepanjang sesi. Pada tahap moderate, sesi seterusnya menggunakan skala 75%. Pada tahap severe, media dihentikan.
- Waze kekal pilihan eksperimen. Handshake pernah ditolak. Utamakan Vela jika peta gagal muncul.
- [Integration checks](https://github.com/mizi709/SplitScreenx/actions/runs/51586733919) dan [build ARM64](https://github.com/mizi709/SplitScreenx/actions/runs/51586734085) lulus untuk RC4. Ujian simulasi tidak mengesahkan paparan launcher, streaming sebenar atau kestabilan pada Civic.

## Panduan untuk Claude dan Codex

Rujuk [panduan integrasi](integration/README.md) untuk urutan build penuh dan [SKILL.md](.claude/skills/android-auto-split/SKILL.md) untuk diagnosis. Kod lama dalam `app/src/main/java/` dikecualikan daripada RC4. Fail manifest dan sebahagian resource di bawah `app/src/main/` masih digunakan. Jangan aktifkan semula shell bridge atau jadikan Shizuku sebagai pilihan fallback.

## Bina dan uji versi 4

Gunakan Linux, JDK 17, Android SDK platform 37.0, Build Tools 36.0.0, Python 3, Git, curl dan unzip. Mulakan dalam checkout bersih tanpa direktori `vela/`.

```bash
set -e
bash integration/test.sh
bash integration/prepare.sh
for pass in 1 2; do bash integration/test.sh; done
(cd vela && bash gradlew --no-daemon :app:compileDebugJavaWithJavac :app:processDebugResources)
bash integration/test.sh --merged
```

Ujian pertama meliputi logik Java. Selepas `prepare.sh`, ujian turut menggunakan kod panel yang dijana. Edit input dalam [standalone](app/src/standalone/java/com/splitscreenx/auto/) dan [integration](integration/). Jalankan Gradle versi 4 dalam `vela/`. Build daripada root sahaja menghasilkan projek lama.

Rujuk [workflow RC4](.github/workflows/rc4-arm64.yml) untuk parameter Compact ARM64, compression, zipalign dan signing. Workflow ini khusus untuk ujian RC4. Sijil pemindahan lama dan signing key sementara tidak boleh digunakan sebagai strategi kemas kini. Semak lint, lesen Vela dan hak pengedaran projection AAR sebelum release awam.

Jalankan `python3 integration/check_standalone.py --apk path/to/signed.apk` pada APK akhir. Semakan ini mencari penanda komponen legasi dalam manifest dan DEX. Sahkan juga tandatangan, alignment dan prestasi peranti secara berasingan.
