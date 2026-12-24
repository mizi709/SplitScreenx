---
name: android-auto-split
description: Use for SplitScreenX Android Auto development, RC4 regression diagnosis, Vela navigation, parked media, standalone builds and device verification.
---

# SplitScreenX standalone development

Start from the current tip of `splitx-4.0-integrated` or work descended from it. RC4 (`72cc51e1e8490e4fb386341551c82572c06e022a`, code 43) is the minimum baseline. Preserve later changes. Read [AGENTS.md](../../../AGENTS.md) for the branch and test policy and [integration/README.md](../../../integration/README.md) for build steps.

**Keep the app standalone without Shizuku.** Never introduce a shell bridge, root, privileged virtual displays, input injection, installer impersonation or host-validation workarounds. This also applies to optional dependencies and troubleshooting advice. The v2 stable branch and excluded phone-app host under `app/src/main/java/` are historical. Port useful logic in isolation.

## Trace the actual v4 path

1. Check the tree and branch before editing. Work in `app/src/standalone/java/com/splitscreenx/auto/` and `integration/`. Review the exact substitutions in `integration/merge.py` alongside each input. Inspect the generated result after preparation. Never patch only the generated copy.
2. Follow projection from `SplitCarService` to `SplitCarActivity` and `SplitLayout`. Distinguish launcher discovery, service binding, handshake, session creation, surface delivery and actual content. Record the first stage that fails.
3. Preserve the built-in, internal Vela navigation service. In landscape, the left third is the map and the right two thirds are media after excluding the divider. Keep the Vela divider fixed. A tap stops active media. Check stacked portrait separately.
4. Trace external YT Auto through `CarSurfacePane`. For the manual YouTube Web fallback use the standalone `WebPane`. Preserve the HTTPS allowlist, user gesture and renderer cleanup. Keep parked confirmation and stop media on pause. Do not resume video automatically after a car reconnect.
5. Treat Waze as experimental. Host acceptance varies by provider. The optional Waze `MapShare` path uses user-consented Android MediaProjection for view-only sharing. This is separate from the retired privileged app host. Do not extend it to capture the entire phone.

## Diagnose by symptom

| Symptom | Evidence and action |
| --- | --- |
| Missing in Android Auto | Check package, launcher settings, enabled state, device and Android Auto versions, projection service and merged metadata. Do not claim an installer guarantees visibility. |
| GPS marker only | Check road geometry, map source, network, offline packs, glyphs and active route independently. Confirm maneuvers on the projected map. |
| Rejected handshake | Record provider and negotiated API. Stop automatic retries on rejection. Keep Vela available. |
| Blank media or frozen video | Compare first frame with sustained motion and controls. Check resize and renderer logs. Offer the manual Web fallback while parked. Never silently switch providers. |
| Resize or reconnect failure | Verify 540 ↔ 492 px at width 960, major resize and rotation. Preserve the 45 s YT Auto create deadline. Test that stop, pause and provider changes cancel pending retries. |
| Heat or stutter | Check thermal events and five-second sampling. Keep active producer scale stable, apply 75% on the next YT Auto start after moderate heat, and stop media at severe heat. |

## Finish the task

Run the [clean build and verification steps](../../../integration/README.md). Keep the RC application ID and Compact ARM64 packaging. Record skipped checks and signing compatibility. Separate JVM and simulated results from emulator, phone and parked Honda Civic RS 2025 observations. A passing build is insufficient evidence of live navigation or playback. Redact personal locations and identifiers from shared logs.
