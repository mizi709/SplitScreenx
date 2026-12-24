---
name: android-auto-split
description: Architecture facts and hard limits for building Android Auto (projection) apps that show other apps or media on the car screen, as learned on SplitScreenX. Use before designing or debugging anything that runs on the Android Auto car display, hosts other apps on virtual displays, or plays video in Android Auto.
---

# Android Auto split-screen: verified architecture notes

Each fact below has its evidence next to it. Re-check facts marked *unverified* before relying on them.

## 1. How apps reach the car screen

| Kind | API | Who hosts the UI | Can a third-party app host it? |
|---|---|---|---|
| Fermata Auto, YT Auto, SplitScreenX | Unofficial `aauto-sdk`: `CarActivityService` + `CarActivity`, intent category `com.google.android.gms.car.category.CATEGORY_PROJECTION` | Android Auto (gearhead) | **No.** `com.google.android.gms.car.a/g` in `aauto.aar` loads `com.google.android.gms.car.DynamicApiFactory` from the gearhead APK through `createPackageContext(...)`, and `newCarActivityServiceProxy` returns the private host binder. Hosting it means reimplementing gearhead |
| Car App Library apps (templates; navigation apps draw the map on a host-provided Surface) | `androidx.car.app.CarAppService` | Android Auto | **No** for production apps. `HostValidator` accepts only allow-listed host signatures or holders of `android.car.permission.TEMPLATE_RENDERER` |
| Media apps (audio) | `MediaBrowserServiceCompat` | Android Auto media template | Partly: any client may connect if the app's caller check allows it. Audio only |

Android Auto shows **one** projection app at a time. The Coolwalk dashboard (map + media card) is built into Android Auto and cannot be extended to arbitrary apps.

**Correction (Dec 2026):** the "No" for Car App Library apps depends on each app's `HostValidator`. In the 3.x/4.x branches a third-party host (`CarSurfacePane`) was rejected by Waze ("security rejected"), but YT Auto 1.11 accepted the handshake (API 7) and delivered a first frame on an emulator. Real video playback that way is unproven (black frame, then a media process crash).

## 2. What SplitScreenX v1.x actually does

```
SplitCarActivity (our aauto CarActivity on the car screen)
  └─ PaneView ×2: a TextureView/SurfaceView whose Surface feeds a trusted VirtualDisplay created by
     the Shizuku shell bridge (uid 2000). `am start --display N` runs the *phone* activity of another
     app on it, and touches are injected with InputManager.injectInputEvent.
```

The CarView and AACast reference APKs use the same model, with root and LSPosed instead of Shizuku.

**Consequence:** each pane shows the app's **phone UI**, not its Android Auto UI. Apps that behave differently on the phone while Android Auto is connected break in a pane:
- **YT Auto:** video only in its own car activity. Field message: "it plays when you open YT Auto in the car". This cannot be fixed.
- **Waze:** pane shows "NEXT TURNS / REPORTS AHEAD" instead of the map. *Unverified cause:* Android Auto connection detection, or secondary-display or size behaviour. v1.6.2 logs `Pane N: top activity …`.
- **Google Maps phone UI:** works in a pane.
- Waze evidence (car test 2026-12-04): top activity is `com.waze/.MainActivity` for both user 0 and the Dual apps clone, so the turn list is a state inside Waze's main activity. Google Maps works in the same pane. Waze users report that the phone opens the turn list by tapping the top banner, and that the phone shows "Reports Ahead" while CarPlay is active. Next check: `Android Auto connection seen by apps of user N: state=…` in the log (bridge `carConnection`, provider `androidx.car.app.connection`).

## 3. Rule for "plays directly in Android Auto"

Content that must behave like Fermata or YT Auto has to be rendered **by our own CarActivity**: our own views, WebView or player on the car window. Running another app's phone UI on a virtual display only approximates it.

- v2.0 adds `native:web` panes (`ui/WebPane.java`): a WebView inside the car activity, defaulting to YouTube mobile. It needs no Shizuku and no virtual display.
- Google blocks OAuth sign-in from embedded WebViews (`disallowed_useragent`, 2021 policy). Expect anonymous YouTube only.
- Never let a WebView hand URLs to other apps (`intent:`, `vnd.youtube:`), because they would open on the phone.
- Handle `onRenderProcessGone`. Returning false kills the whole app process, which ends the Android Auto session.

## 4. Platform rules that bit us

- Android Auto lists sideloaded projection apps only when the installer is `com.android.vending`, or when AA developer settings → Unknown sources is on. Use `pm install -i com.android.vending` through the shell bridge. After an update, Android Auto may need a force-stop to refresh its launcher list.
- Shell uid 2000 holds ADD_TRUSTED_DISPLAY, INJECT_EVENTS, MANAGE_ACTIVITY_TASKS and INTERNAL_SYSTEM_WINDOW, so no root is needed.
- 30 Hz virtual display sampled by the roughly 30 fps Android Auto encoder produces stutter. Render at 60 Hz.
- Pane smallest width below 320 dp makes apps switch to odd layouts.
- An in-app updater must run detached (`setsid`), because `pm install` kills our process and the bridge.

## 5. Build & verify (this repo)

- Local javac check against `android-34.jar` plus the aauto, Shizuku and hiddenapibypass jars. Generate strings from `i18n/strings.py`, kept in the session scratchpad.
- The real build runs in GitHub Actions and is published as prerelease tag `build-<branch>`. Verify the APK with androguard (version, signer `CE 54 A2 E7…`, strings).
- Test without a car: in-app 🚗 car simulation (CarSimLayout). It uses the car render path but has no Android Auto connection.
