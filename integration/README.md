# SplitScreenX 4 · standalone integration

Use the latest `splitx-4.0-integrated` descendant of [RC4](https://github.com/mizi709/SplitScreenx/commit/72cc51e1e8490e4fb386341551c82572c06e022a). Preserve integrated Vela and the standalone host without Shizuku. See [AGENTS.md](../AGENTS.md) for change policy and the [device checklist](../README.md) for parked testing.

## Which files control the build?

| Path | Role |
| --- | --- |
| `app/src/standalone/java/` | Active host inputs including CarSurfacePane, WebPane, RenderPolicy and SessionPolicy |
| `app/src/main/AndroidManifest.xml`, selected `app/src/main/res/` and `app/aauto.gradle` | Shared inputs consumed by the integration script |
| `app/src/main/java/` | Excluded legacy implementation. Never import the shell bridge, app launcher or privileged display code. |
| `app/build.gradle`, root Gradle wrapper and `app/sideload.jks` | Older root build. Its version, public test signer and packaging are unrelated to the current RC package. |
| `integration/vela.rev`, `prepare.sh` and `merge.py` | Pin upstream Vela, compose the host, rewrite legacy defaults and fetch verified runtime inputs |
| `vela/` | Generated v4 Gradle project. Recreate in a clean checkout after input changes. Preserve any local edits first. |

The standalone input retains v3.3 strings for the older root variant. In the generated app, verify that the default is built-in Vela with a fixed 1:2 split, no separate Vela installation prompt and no external Vela package query. Keep the optional, consent-based Waze sharing path distinct from the retired privileged bridge.

## Clean build and regression tests

Use Linux, JDK 17, Android SDK platform 37.0, Build Tools 36.0.0, Python 3, Git, curl and unzip. Run these commands from the repository root in a clean checkout with no existing `vela/`. Stop if a command fails.

```bash
set -e
bash integration/test.sh
bash integration/prepare.sh
for pass in 1 2; do
  bash integration/test.sh
done
(
  cd vela
  bash gradlew --no-daemon :app:compileDebugJavaWithJavac :app:processDebugResources
)
bash integration/test.sh --merged
(
  cd vela
  bash gradlew --no-daemon :app:checkDebugDuplicateClasses \
    :app:testDebugUnitTest --tests 'app.vela.car.*' \
    :core:testDebugUnitTest --tests 'app.vela.core.nav.*'
  bash gradlew --no-daemon :app:mergeProjectDexDebug :app:mergeExtDexDebug \
    :app:mergeLibDexDebug :app:mergeDebugNativeLibs \
    :app:mergeDebugJavaResource :app:mergeDebugAssets
)
```

The first run checks source inputs, policy and geometry. Preparation runs tests again against the composed layout and timeout logic. The merged check verifies the debug application ID, launcher and service visibility. The debug ID is `com.splitscreenx.auto`. The RC ID is `com.splitscreenx.auto.rc`. Do not assume a v3.3 install upgrades into the RC package.

## Workflow selection and delivery

- [Integration CI](../.github/workflows/build.yml) compiles and tests without releasing an APK. Check the run for the exact commit.
- [RC4 packaging](../.github/workflows/rc4-arm64.yml) records the device-test recipe. RC2 and RC3 workflows are historical snapshots. These versioned workflows trigger on edits to their own files. Do not edit an old workflow to trigger a new release.
- For a requested successor APK, adapt a copy with a new name, trigger path, version, verification assertions and secure artifact delivery. Set the code above the latest released code. Use `-PcompactArm64` in the prepared project. The development defaults written by prepare.sh are not release metadata.
- Keep private signing material outside Git. Never reuse historical transfer certificates or assume a previous ephemeral signer is available. Verify certificate continuity before advising an in-place update. Uninstalling clears app data.
- Verify the final package identity, compressed DEX and ARM64-only native libraries, 16 KB alignment, APK signature, digest and size. Run `python3 integration/check_standalone.py --apk path/to/signed.apk` on the actual APK. This check supplements signature and alignment verification. Report deviations from RC4's 50.67 MiB.
- RC4 disabled shrinking and skipped release lint. Run release lint and review projection AAR rights, upstream notices and Vela GPLv3 source obligations before public distribution.

## What counts as validation?

Use Session log and Check car panels while parked. Confirm rendered roads, live position, guidance and moving media together. Check touch controls, stop, resize, pause, reconnect, denied location, unavailable media and thermal pause. Record phone and head unit results separately. A GPS marker, frame callback or non-flat sample alone is inconclusive.

The [earlier emulator notes](https://github.com/mizi709/SplitScreenx/blob/13ae8f3f6e3df3ccdb06ca5195f4c802ca99a954/integration/README.md) preserve RC1 findings for regression analysis only. Use the current tests and fresh device evidence for later builds.
