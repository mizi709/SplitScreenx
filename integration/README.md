# SplitScreenX 4.0 development

Run from repository root on Linux with JDK 17, Android SDK platform 37.0 and Build Tools 36.0.0, Git, Python 3, curl and unzip.
The root app is the v3.3 input. Do not build the root project for v4.

    bash integration/test.sh
    bash integration/prepare.sh
    cd vela
    bash gradlew :app:compileDebugJavaWithJavac :app:processDebugResources

Use a clean checkout. The prepared vela directory is the v4 project. It uses the pinned PimpinPumpkin/Vela revision in vela.rev (GPL-3.0, see the fetched LICENSE), its Application, AndroidX service and navigation code. The SplitScreenX projection host runs in that same application. No standalone Vela installation is needed by design. YT Auto is still a separate media provider. Waze remains optional.

Release is on hold. Before distribution review licenses including the projection AAR, retain upstream notices, and provide corresponding source under GPLv3. No signing keys or APK upload in this workflow.

## Pending tests on target hardware
- Clean install and upgrade from v3.3 with flip, clock and 60/40 settings. Verify one launcher and no separate Vela package. Allow location from Maps and start guidance while parked.
- Verify actual map tiles, live location and maneuvers in the left third. Start YT Auto while parked, check right two thirds for decoded frames and working controls. Record measured panel bounds excluding divider, screenshot and device logs. Blank frames fail.
- Stop video before driving. Check pause/resume, disconnect/reconnect, route end, denied location, missing media service, thermal pause and Waze fallback. Never infer a successful car session from arithmetic, preview or compile checks.

## Local verification, 16 December 2026

Vela revision `2aa50a7f46200e82870e2dbf6222e4f93c38d260`. Tested the assembled source tree using JDK 17, Gradle 9.8.0 and Android Gradle Plugin 9.4.1. The checkout was staged from pinned archives, with an environment-local download cache for public dependencies. The GitHub Actions run itself is unverified.

| Check | Observed |
| --- | --- |
| Android debug Kotlin, Java and linked resources | Pass, 38 Gradle tasks |
| Merged manifest | One SplitScreenX launcher, internal Vela service, exported projection service |
| Vela navigation JVM suites | 748 tests across 101 suites, no failures, errors or skips |
| Vela car JVM suites | 145 tests across 22 suites, no failures, errors or skips |
| Layout | 22,662 arithmetic cases and 140 simulated View configurations passed |
| Duplicate class check, project, library and external DEX, native and Java resource merges, assets | Pass |
| Physical projection, live GPS, tile visibility, YT Auto playback | Untested. No device attached. No APK packaged. |

### Reproduce after preparation

From the repository root run `bash integration/test.sh --merged` after processing debug resources. The same commands are in the branch workflow.

    cd vela
    bash gradlew :app:checkDebugDuplicateClasses :app:testDebugUnitTest --tests 'app.vela.car.*' :core:testDebugUnitTest --tests 'app.vela.core.nav.*'
    bash gradlew :app:mergeExtDexDebug :app:mergeLibDexDebug :app:mergeDebugNativeLibs :app:mergeDebugJavaResource :app:mergeDebugAssets :app:mergeProjectDexDebug

### Parked device check

With a running car projection and playback, use **Check car panels** in the phone UI. It reads the actual panel bounds including media scaling, frame counts, age and a temporary downsampled texture. It does not save the image. A flat or protected frame is inconclusive. Recheck after pause and reconnect. Confirm the moving map and content visually because frame detail alone can also come from a loading screen. YT Auto is external and requires a compatible media service.

## 17 December 2026 · Android 13 emulator

Signed RC1 uses package `com.splitscreenx.auto.rc`, version code 40, a dedicated test key and a separate data directory from v3.3. The original test key is unavailable for subsequent releases. Install builds signed by a different key under a different package or remove the test build first, which clears its data.

APK SHA-256 `6ede115cfb042c884a3b4997778caaafde472970516bc5ac3038fdddbd44ce35`. Signature and alignment checks passed. Clean installation and launcher startup succeeded. Installed YT Auto 1.11 separately. No standalone Vela package was installed. Software emulation produced system and System UI ANRs. Error dialogs were suppressed for further testing. Do not use these runs to estimate performance.

In phone preview at 960 × 540, the internal navigation service negotiated API 8 and received simulated GPS near Kangar. Both sides received 312 and 624 px respectively with a 24 px divider. When the Android navigation bar appeared the height changed from 540 to 492 px. Vela logged a surface lock warning at resize and delivered a new frame. The local Kangar PMTiles test fixture was loaded separately on the emulator and is excluded from the APK. DNS failed for remote fonts. The GPS marker appeared, but road geometry was missing in early captures.

YT Auto negotiated API 7. The initial creation timed out. The next attempt delivered a first frame, followed by a 20 s surface timeout after resize. The captured media frame was black. A first-frame callback alone does not demonstrate video playback. Retry at 624 × 492 delivered the YT Auto offline screen. Chromium reported a renderer crash in the external media process and SplitScreenX showed disconnected. Roads were still missing. No successful guidance or playback. Recheck on a connected phone and physical head unit before release.

### Build an equivalent test variant

In the prepared vela directory create `rc.gradle` with the following content. Use your own test keystore and set VELA_KEYSTORE_PATH, VELA_KEYSTORE_PASSWORD and VELA_KEY_ALIAS privately. This workaround disables shrinking due to build memory limits. Release lint was skipped. Rerun lint before distribution.

```groovy
beforeProject { p ->
    p.pluginManager.withPlugin("com.android.application") {
        p.androidComponents.finalizeDsl { android ->
            android.buildTypes.getByName('release').shrinkResources = false
            android.buildTypes.getByName('release').minifyEnabled = false
        }
    }
}
```

    bash gradlew --no-daemon --max-workers=2 -I rc.gradle -PappId=com.splitscreenx.auto.rc -PappVersionName=4.0.0-rc1 -PappVersionCode=40 :app:assembleRelease -x lintVitalRelease
