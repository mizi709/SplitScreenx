# SplitScreenX contributor instructions

## Start from RC4 and preserve later work

- Use `mizi709/SplitScreenx` on `splitx-4.0-integrated`, or a task branch descended from its current HEAD. RC4 is commit `72cc51e1e8490e4fb386341551c82572c06e022a` (4.0.0-rc4, code 43). Treat it as a minimum baseline. Never reset newer work to this commit.
- Check the working tree, current branch, upstream and latest changes before editing. In a Git checkout, fetch the integration branch and check ancestry with `git merge-base --is-ancestor 72cc51e1e8490e4fb386341551c82572c06e022a HEAD`. If history is shallow, fetch the missing history first. Preserve uncommitted changes. If on a legacy branch, start a clean worktree from the current integration tip.
- Read README.md and any available device reports. Use [the v4 build guide](integration/README.md) and [the Android Auto skill](.claude/skills/android-auto-split/SKILL.md). The old `ccr-583eed07-f7bp52` line, v2.4.0-stable and the root Gradle application are historical. Do not merge those branches wholesale. The obsolete host was removed. Keep host code in `app/src/standalone/java/`. The manifest and selected resources under `app/src/main/` remain active inputs.

## Architecture constraints

**Keep SplitScreenX standalone without Shizuku.** Do not add Shizuku dependencies, providers, permissions, setup prompts, optional fallbacks, ShellBridge, privileged virtual displays, root or wireless-debugging requirements. Port useful logic selectively. If a provider rejects a handshake, report it and keep the supported fallback. Do not spoof identities or bypass host validation.

- Preserve integrated Vela, one launcher, internal navigation service and the projected SplitCarService. Keep the default landscape map on the left and media on the right at 1:2 excluding the divider. Preserve portrait layout and separate phone preview from car projection.
- Keep external YT Auto and the manual in-process YouTube Web fallback. Preserve parked-only prompts, gesture-based playback, HTTPS origin checks and teardown on pause or release. Do not start video automatically after reconnect. Keep Waze experimental.
- Preserve stable producer dimensions during transient system-bar resize, the 45-second YT Auto create deadline, bounded per-pane retries and cancellation on stop. Keep thermal monitoring and severe heat shutdown. Apply reduced YT Auto scale on the next start to avoid rebuilding an active renderer.

## Change and verify

1. Edit `app/src/standalone/java/com/splitscreenx/auto/` and `integration/`. Review `integration/merge.py` before changing source text that it patches. Pin Vela in `integration/vela.rev`. Never rely on edits made only under generated `vela/`.
2. Follow the clean build sequence in [integration/README.md](integration/README.md). Add a regression test for the failure being fixed. Repeat the prepared test suite at least twice before packaging. Check layout, timeouts, retry cancellation, thermal behavior and WebView lifecycle as applicable. Run the integration workflow and inspect its actual result.
3. For an APK, build from `vela/` with `-PcompactArm64`. Retain `com.splitscreenx.auto.rc` for this RC line and increment the version code relative to the latest build. Use [Compact ARM64 verification](.github/workflows/compact-arm64.yml) for packaging checks. Keep the version flags and metadata assertions in sync. The CI key is disposable and the job publishes nothing. Only deliver a requested build using separate secure signing and delivery. Do not reuse expired transfer credentials, publish private keys or promise in-place updates without matching signers.
4. Verify the final manifest, ARM64-only native libraries, compressed DEX and native code, 16 KB zip alignment, signature, SHA-256 and size against the RC4 reference of 50.67 MiB. Run `python3 integration/check_standalone.py --apk path/to/signed.apk` to inspect manifest and DEX markers. Check dependency provenance separately. Never use the public root test keystore for RC updates. Report any lint or device checks skipped.
5. Keep build, simulation, Android device and parked Civic results separate. A handshake, GPS marker or first frame alone does not prove navigation or playback. Verify roads, active guidance and moving video together, then resize, pause, reconnect and heat behavior. Leave hardware status pending without evidence.

Update README.md and both agent guides when the baseline or architecture changes. Record the branch, commit, tests and remaining risks in the handoff.
