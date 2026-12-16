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
