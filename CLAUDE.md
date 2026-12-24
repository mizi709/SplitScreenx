# Claude Code · SplitScreenX

**Continue the standalone RC4 line on `splitx-4.0-integrated`. Never revert to Shizuku.** Use the latest descendant of RC4 (`72cc51e1e8490e4fb386341551c82572c06e022a`). Preserve subsequent changes.

Read [AGENTS.md](AGENTS.md) in full before editing. It is the shared engineering and verification guide for Claude and Codex. [README.md](README.md) gives the current build sequence, device checklist and known limits.

## Avoid the previous branch mix-up

- Confirm the checkout and RC4 ancestry first. The former default `ccr-583eed07-f7bp52` and v2.4.0-stable use a different architecture. Do not continue development there or merge that implementation into v4.
- Use [the Android Auto skill](.claude/skills/android-auto-split/SKILL.md) for diagnosis and [the integration guide](integration/README.md) for build commands. Ignore the excluded `app/src/main/java/` implementation and its legacy installer advice. Do not restore ShellBridge, Shizuku setup or privileged services, even as a fallback.
- Preserve integrated Vela on the left third, YT Auto on the right two thirds and manual YouTube Web for parked use. Retain thermal protection, bounded recovery and the RC3 timeout fix. Keep Waze optional.
- Change the standalone inputs and integration scripts. Build the prepared `vela/` project with Compact ARM64 for device APKs. Run repeated regression tests before packaging and verify the final APK as specified in AGENTS.md.

The next priority is evidence from the Android phone and parked Honda Civic RS 2025. Investigate actual logs before changing the architecture. Report unverified playback and navigation honestly.
