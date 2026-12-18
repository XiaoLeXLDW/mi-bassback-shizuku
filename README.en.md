<p align="center"><img src="branding/generated/desktop-web/icon-256.png" width="120" height="120" alt="BassBack"></p>
<h1 align="center">BassBack · 低音回来</h1>
<p align="center"><a href="README.md">简体中文</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/releases/latest">Releases</a> · <a href="CHANGELOG.md">Changelog</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/issues">Issues</a> · <a href="https://github.com/XiaoLeXLDW/mi-bassback-shizuku/actions/workflows/android.yml">Actions</a></p>
<p align="center">Android 10+ (API 29+) · v1.0.0 · <code>moe.xldw.bassback</code></p>

Some low-latency media tracks bypass the speaker effects on Xiaomi devices. BassBack routes eligible media into a local remote submix and plays the PCM through a regular stereo music track. The system decides whether the output reaches the spatializer or virtual bass chain. BassBack leaves the source flags, system volume and effects settings intact.

**Use native Stellar or Shizuku / Sui.** Automatic mode prefers an available Stellar service, then tries Shizuku. The source manifest requests no permissions. The packaged APK requests only the Shizuku manager’s custom permission.

## Listen and compare

1. Download `BassBack-1.0.0-release-signed.apk` from [GitHub Releases](https://github.com/XiaoLeXLDW/mi-bassback-shizuku/releases/latest), verify its `.sha256` checksum, install it, and start Stellar or Shizuku. Choose Automatic or a specific backend, enable the relay and confirm access in the manager.
2. Pick launchable applications by name or package. RedNote is preselected on first launch if available. An explicitly empty selection stays empty. Leave the speaker restriction on for the first comparison.
3. Play a familiar clip. The standby badge should change to active, with the application, sample rate and block counters visible. Spatializer support and enabled status indicate capability only.
4. Keep playback and volume unchanged. Use the A/B control to switch to the original output and back. It keeps the service connected and reassesses the audio route. A route change can cause a brief gap.
5. Stop and exit before changing backends. Closing the activity leaves the daemon running. If shutdown is unconfirmed, restore access to the original manager and retry stopping.

Add the Quick Settings tile in the app or from the system tile editor. It starts or stops the service when access is available and opens the app for authorization otherwise. English, Simplified Chinese, Traditional Chinese and system language are available. The theme follows the system.

### Shizuku and Sui

Stop the previous backend, check that Shizuku is running, select Shizuku / Sui and enable the relay. Approve the request in Shizuku and check BassBack in the authorized apps list. Sui uses the same option. If you see `SHIZUKU_SOURCE_AMBIGUOUS`, check Stellar’s Shizuku compatibility setting so that only one provider supplies the compatibility Binder.

BassBack registers `rikka.shizuku.ShizukuProvider` explicitly. The standard 13.1.5 provider AAR contributes `moe.shizuku.manager.permission.API_V23` and `moe.shizuku.client.V3_SUPPORT=true` through manifest merging for [Binder delivery](https://github.com/RikkaApps/Shizuku/blob/master/server/src/main/java/rikka/shizuku/server/BinderSender.java#L128-L153) and [manager discovery](https://github.com/RikkaApps/Shizuku/blob/master/server/src/main/java/rikka/shizuku/server/ShizukuService.java#L381-L411). Access still requires your approval.

## Audio and privacy

| Condition | Behavior |
| --- | --- |
| Selected apps | Resolve package ownership at runtime. For a shared UID every owner must be selected. |
| Global | Match unspatialized media or low-latency media (0x100). If spatialization information is unavailable, match media usage. One excluded owner protects the entire UID. Exclude latency-sensitive games. The two lists are independent. |
| Standby or bypass | Keep callbacks and guard monitoring online without a registered mix or PCM worker. Calls, non-normal audio modes and disallowed routes suspend the relay. Unknown routes are blocked in speaker-only mode. |
| Active playback | Match UID and media usage. Multiple media streams from the same UID can be routed together. The output is excluded from capture. System, shell and app UIDs are never targets. |
| Muted playback | After 1500 ms of consecutive blocks with every sample at or below 8 in absolute value, pause and flush the output track. The UI reports sleeping output while the policy stays registered and the worker keeps reading in RELAYING. |

The first block with a sample above 8 in absolute value resumes the output and is written in full, even if RedNote reuses the same STARTED player. No A/B toggle or policy change is needed. Actual amplifier power and wake latency depend on the device.

When the last matching player leaves STARTED, BassBack keeps the current mix and PCM worker for up to **800 ms**. If the same set of UIDs resumes, playback reuses both. Repeated callbacks cannot extend the deadline. If the final check still finds no match, the worker stops and the policy is unregistered. A new nonempty UID set replaces the mix immediately. Bypass, calls, blocked routes, deselection and shutdown skip the delay.

The input must be REMOTE_SUBMIX. Audio stays in memory at 48 kHz, stereo, 16-bit PCM. Each 10 ms block holds 960 samples. Writes have a deadline to bound backlog, so overload can cause a brief dropout. The relay adds latency. The pump wipes its buffer, pauses, flushes and releases the output, unregisters the policy and releases the input on exit.

A single control thread serializes route transitions. The client checks protocol and generation, records the owning manager and checks Binder death before switching. A timeout leaves the service marked unconfirmed. Forced process death may bypass Java cleanup hooks and leave cleanup to Android.

There are no network, microphone, storage or broad package-query permission requests. Permissions on exported components restrict callers. Granting manager access still lets a separate process run as shell or root. It checks MODIFY_AUDIO_ROUTING before use. No audio is stored or uploaded. Preferences and session ownership stay in local app storage.

## Xiaomi 17 Ultra observations

The Leica Edition ran HyperOS 4 / Android 17 on the built-in speaker. RedNote's original track carried `FLAG_LOW_LATENCY` (`0x900`), which can select `low_latency_out`. The replacement music track (`0x1C00`) let the system select a standard music route.

| Spatial audio | Observation |
| --- | --- |
| On | On December 17, 2026 the independent prototype reached `spatial_out` with `isSpatialized=true` and `miSpatializer` enabled. It reported zero underruns over roughly 20 seconds. This path can provide spatial audio and virtual bass, depending on system settings. |
| Off | On December 18 the 0.1.0 Debug app used Stellar and `deep_buffer_out` with MiSound enabled and active. Stable playback advanced 220,800 frames over about 4.6 seconds with zero underruns. The owner confirmed the sound was satisfactory. The music route can use the system's MiSound or Dolby processing. Dolby DAP was off during this test. |

The older app rebuilt the mix after a 14 ms pause and recorded an underrun on the retiring track. Version 1.0.0 covers this sequence in offline tests. The new package has not been retested on the phone.

## Build and verification

Building requires JDK 17, Android SDK Platform 35, and Build Tools 35.0.0. The project pins Gradle 8.9 and AGP 8.7.3 with `minSdk 29` and `targetSdk 35`. Both `gradlew` and `gradlew.bat` isolate Gradle caches and temporary files inside `.gradle-user-home/` and `.local/`.

### Cross-platform Gradle build

With `JAVA_HOME` and `ANDROID_HOME` configured on Linux, macOS, or Windows (internet access required on the first run):

```bash
./gradlew --no-daemon :app:testStellarLifecycle :app:testDebugUnitTest :app:testReleaseUnitTest :app:lintDebug :app:lintRelease :app:assembleDebug
```

### Windows verification and offline build

The PowerShell scripts support Windows PowerShell 5.1 and PowerShell 7. Pass `-Online` once on a fresh machine to populate `.gradle-user-home`, then run fully offline verification builds:

```powershell
.\scripts\verify-repository.ps1
.\scripts\build.ps1 -Variant Debug -Online   # first run on a fresh cache; omit -Online afterwards
.\scripts\build.ps1 -Variant Debug
.\scripts\build.ps1 -Variant Release
.\scripts\build.ps1 -Variant Release -LocalReleaseSigning
```

`scripts/prepare-build.ps1` locates JDK 17 (`JAVA_HOME` or local Microsoft JDK 17) and mirrors SDK Platform 35 and Build Tools 35.0.0 from `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `.tools/android-sdk`, `.local/sdk-35`, or the default local SDK into `.local/sdk-35`, writing an ignored `local.properties`. Air-gapped workstations can optionally set `BASSBACK_OFFLINE_SEED` to reuse caches from an existing local project.

`scripts/verify-repository.ps1` verifies the in-repo `branding/` tree and copied Android launcher resources against `scripts/branding.sha256`. To re-verify icon geometry against an external read-only `moe-icon-kit` checkout (requires Python, NumPy, and Pillow):

```powershell
.\scripts\verify-repository.ps1 -IconKit "<path-to-moe-icon-kit>"
python -B "<path-to-moe-icon-kit>/tools/verify_icon.py" --out ".\branding\generated"
```

Both variants run JVM unit tests and a production-source lifecycle harness with substitute manager, Binder, and audio transports. The build script checks Lint, manifest permissions, DEX classes, packaged notices, 4-byte alignment, and signing state, outputting APKs and `.sha256` sidecars in `dist/`. Signed releases must pass both v2 and v3 verification.

### Signing and upgrades

- Debug uses a development key. Release without credentials produces an unsigned APK. Sign it and recalculate the checksum before distribution.
- `-LocalReleaseSigning` creates a 30-year RSA-2048 certificate once and reuses `.local/signing/bassback-release.jks`. Only this mode reads `bassback-release.properties` beside it. Back up both files together in encrypted storage. Keep them out of version control and distributions. Restore the originals if either file is missing.
- For external signing, set `BASSBACK_KEYSTORE`, `BASSBACK_STORE_PASSWORD`, `BASSBACK_KEY_ALIAS` and `BASSBACK_KEY_PASSWORD` and run the regular Release command. Set all four or none. Do not combine external credentials with local signing.
- Before switching certificates, including Debug to Release, stop the service in the old app, confirm shutdown, uninstall it, install the new APK and authorize again. Uninstalling clears local preferences. With the same signing certificate you can upgrade in place. Generation 3 rejects and retires older services on connection.

[Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) · [Changelog](CHANGELOG.md) · [MIT License](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
