# Klicker

An Android autoclicker for Android 10 through Android 16 (API 29–36) with nine click modes (including Smart Steps), bounded macro capture/replay, looping, three input backends (Accessibility, Shizuku, and Root), local profiles and recordings, and no functional feature gating.

## Features

- **Nine click modes** (Single/Free Run, Multipoint, Synchronous, Long Click, Replay, Sliding Click, Perimeter, Region, and Steps) with looping across modes plus bounded macro capture and replay.
- **Smart Steps with opt-in structural UI bounds matching**: targets can be located by on-screen element bounds only when explicitly enabled.
- **Three input backends**:
  - **Accessibility (`KlickerService`)**: stock-device floor, 140+ CPS measured on unmodified stock devices.
  - **Shizuku**: shell-UID input injection via separate Shizuku setup and authorization.
  - **Root (`uinput_helper`)**: C11 `uinput` binary; consumes an existing root grant and never acquires root.
- **Translucent floating control rail** with five themes (`ObsidianDark`, `GraphiteDim`, `AlabasterLight`, `ForgeIndustrial`, `PhosphorScope`).
- **Hardware kill-switch**: pressing Power or Volume stops an active run and releases every contact.
- **Locales**: `en`, `pt-rBR`, and `es`.
- **Presentation-only cosmetics**: all 22 cosmetic items are free. No ads, no Play Services, no `INTERNET` permission.

Modules: `core-model`, `core-engine`, `core-store`, `backend-api`, `backend-a11y`, `backend-shizuku`, `backend-root`, `app`. See [architecture.md](architecture.md) for details.

## Build

Use the Gradle wrapper. The daemon and compiler toolchain require JDK 21; daemon
criteria select 21 even when the host's default Java is a newer version. Gradle
can provision a missing toolchain through the configured resolver. Initial
provisioning and dependency resolution require network access.

Install Android SDK platform 36 and configure its location through `ANDROID_HOME`
or an ignored `local.properties`. Never commit SDK paths or signing material.

PowerShell:

```powershell
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat test lint :core-engine:planHarness :app:assembleRelease :app:compileDebugAndroidTestKotlin --console=plain
```

POSIX / Git Bash shell & quality gates:

```sh
export ANDROID_HOME=/path/to/android-sdk
./gradlew test lint :core-engine:planHarness :app:assembleRelease
bash tools/check_no_hardcoded_strings.sh
bash tools/check_locales.sh
bash tools/check_dex_clean.sh
```

Device-only instrumented tests (`19` `androidTest` suites) require an attached Android device.

## License

Copyright (c) 2026 protoncracker.

Licensed under GNU GPL version 3 or any later version (`GPL-3.0-or-later`).
See [LICENSE](LICENSE) for the full text.

## Safety and distribution contracts

Every run requires a deliberate human action. Boot, restored grants, and
foreground-app changes restore readiness only. Every stop path releases all
contacts. Device verification requires an explicitly designated test device.

Klicker contains no ads and no ad SDK; `ModuleDependencyTest` and `tools/check_dex_clean.sh` keep it that way.
Randomization varies contact position and timing; it provides no concealment
or bypass of another application's automation detection.
