<p align="center">
  <img src=".github/assets/samsung-camera-enhancer-banner.svg" alt="SamsungCameraEnhancer" width="100%" />
</p>

<p align="center">
  <img alt="Status: Beta" src="https://img.shields.io/badge/status-beta-8b8cff" />
  <img alt="Android 17" src="https://img.shields.io/badge/Android-17-3DDC84?logo=android&amp;logoColor=white" />
  <img alt="One UI 9" src="https://img.shields.io/badge/One%20UI-9-78baff" />
  <img alt="Xposed API 82" src="https://img.shields.io/badge/Xposed%20API-82-6C63FF" />
  <a href="https://github.com/igorcv88/SamsungCameraEnhancer/actions/workflows/build-apk-release.yml"><img alt="Release build" src="https://img.shields.io/github/actions/workflow/status/igorcv88/SamsungCameraEnhancer/build-apk-release.yml?branch=main&amp;label=release%20build" /></a>
  <a href="https://github.com/igorcv88/SamsungCameraEnhancer/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/igorcv88/SamsungCameraEnhancer?label=release" /></a>
  <a href="https://github.com/igorcv88/SamsungCameraEnhancer/releases"><img alt="Downloads" src="https://img.shields.io/github/downloads/igorcv88/SamsungCameraEnhancer/total" /></a>
  <a href="https://github.com/igorcv88/SamsungCameraEnhancer/stargazers"><img alt="Stars" src="https://img.shields.io/github/stars/igorcv88/SamsungCameraEnhancer?style=flat&amp;logo=github&amp;label=stars" /></a>
  <a href="https://github.com/igorcv88/SamsungCameraEnhancer/network/members"><img alt="Forks" src="https://img.shields.io/github/forks/igorcv88/SamsungCameraEnhancer?style=flat&amp;label=forks" /></a>
  <a href="LICENSE"><img alt="Custom license" src="https://img.shields.io/badge/license-custom-blue" /></a>
</p>

<p align="center">
  <strong>Native front-camera processing for more natural photos and UHD60 video in Samsung Camera.</strong>
</p>

SamsungCameraEnhancer is an independent LSPosed module created to improve the appearance of the Samsung Galaxy S25 Ultra's front camera while preserving the native camera application, its capture workflow and high-quality video. It began with a comparison between Samsung Camera and Snapchat, whose front-camera color rendering was preferred by the developer.

Instead of applying a filter to the finished image, the module changes selected camera-session and request parameters to use existing Samsung/Qualcomm processing paths. **Mode 2** is the default. The rear camera and nonmatching modes retain their original behavior.

> [!IMPORTANT]
> Beta software for one audited device and firmware, not a universal camera replacement. Root with LSPosed is required for the hooks. This project is independent and is not affiliated with Samsung, Qualcomm or Snapchat.

## Features and current status

| Mode | Current behavior |
| --- | --- |
| Ordinary front photo | Mode 2 requests the standard STILL_CAPTURE use case for the identified full-size JPEG/YUV pair when the session is supported. Original capture requests, client, exposure and other streams are preserved. The developer confirmed successful still capture and preferred the R16 appearance; the effective photo stream change is not independently confirmed by a supplied R16 log. |
| Ordinary front UHD60 SDR video | Mode 2 uses standard VIDEO_RECORD for the verified UHD recorder output, late ISP client 4 and fixed AE range [60,60]. UHD HEVC 59–60 FPS was observed in physical testing; native stabilization and bitrate configuration are preserved by design. |
| Comparison profiles | Original Samsung, Tardio 1 and earlier experimental ISP profiles remain selectable for controlled comparison. |
| Rear photo/video and Pro modes | Unchanged by the default profile. |
| Diagnostics | Sampled Camera2 and Core2 requests/results, stream configuration, recorder/codec and selected SDK/pipeline events. WhatsApp and Snapchat support in the main module is observational only. |

The default video profile is restricted to ordinary front UHD60 SDR. Other resolutions, HDR, Pro modes and arbitrary third-party cameras have not been validated for this treatment. Earlier experimental profiles may reduce cadence or stabilization. Adaptive shadow recovery and a universal per-app processing engine are future research, not current functionality.

## Requirements and compatibility

- Galaxy S25 Ultra **SM-S938B**, Android 17 / One UI 9, firmware **S938BXXUCDZIF**.
- Samsung Camera **17.0.00.43** (version code 1700043000); the mutation path verifies the exact classes2.dex hash as well as firmware/model.
- Rooted device with a working LSPosed installation supporting the Xposed API 82 interface used by this module.
- For the validated video path: ordinary front video, UHD, 60 FPS, SDR. Unsupported builds or unmatched configurations are not forced into the experimental path.

## Installation and use

1. Download the signed SamsungCameraEnhancer APK from [GitHub Releases](https://github.com/igorcv88/SamsungCameraEnhancer/releases), or a current signed [PR artifact](https://github.com/igorcv88/SamsungCameraEnhancer/actions/workflows/audit-build.yml) for testing.
2. Install the APK, enable the module in LSPosed and select **Samsung Camera** (`com.sec.android.app.camera`) as its scope.
3. Open SamsungCameraEnhancer and verify **Modo 2 · Foto e vídeo frontal (padrão)** is selected. The first R16-or-later upgrade migrates the previous selection once; subsequent choices are retained.
4. Close Camera, force-stop it once, then reopen. Use normal front Photo or UHD60 SDR Video. No additional filters or manual exposure adjustments are required.
5. To compare, select **Original Samsung** or **A tardio · AE fixo em 60 FPS**, force-stop Camera once and reopen.

For recovery, select Original Samsung or disable the module in LSPosed, then restart Camera. The module does not replace the camera APK, patch system partitions or require a separate native injector.

## How it works

The module uses the verified Samsung Core2 and Android Camera2 session/request boundaries. It identifies the front logical camera and ordinary photo/video makers, checks the device/firmware/APK signature, and preserves the original capture configuration except for explicitly selected parameters.

- **Video:** the validated recorder surface is identified by its actual MediaRecorder size/rate and identity, including the provisional 1×1 surface before configuration. The output use case changes from the Samsung vendor value to VIDEO_RECORD. The initial request is preserved; late repeating requests use client 4 and AE [60,60]. Matching one-shot video requests align with the active session to reduce record-stop reconfiguration inconsistencies.
- **Photo:** the identified full-resolution JPEG and YUV outputs are copied with STILL_CAPTURE as the use case. The original client 0, shooting mode, AE and request identities are retained; RAW, preview, thumbnail and draft streams are untouched. The candidate must pass the session-support check.
- **Settings:** an app-private preference is shared through a read-only ContentProvider restricted to the verified caller UID/package. The UI shows the selected profile, not proof of actual HAL application.
- **Logging:** `SCEAudit` records bounded, allowlisted metadata and lifecycle events. The module does not transmit diagnostics or capture/store user images itself. The existing collector is opt-in; logs from other system components may contain personal information.

See [front-video investigation](docs/front-video-experiment.md), [R12–R16 implementation and physical results](docs/front-video-r12.md), and [pipeline investigations](docs/front-video-r10.md).

## Separate Snapchat experiment

<img src=".github/assets/snapchat-capture-experiment-icon.svg" alt="Snapchat Capture Experiment icon" width="64" align="left" />

The optional **Snapchat Capture Experiment** is a separate APK/package (`com.igorcv88.snapchatcapture`), with its own profile picker and LSPosed scope limited to Snapchat. It is a research build, not a feature of the normal SamsungCameraEnhancer APK.

It offers Original, a 30 FPS Samsung VDIS request, and a 60 FPS experiment with VDIS off. The original SDK/reader/encoder path is observed and selectively modified. Physical testing has **not** demonstrated effective VDIS or 60 FPS capture, and the HD/QHD resolution regression remains under investigation. A successful AE request or VDIS flag is not proof of working stabilization or 60 unique frames per second.

Use the separate signed PR artifact, scope it only to Snapchat, and avoid enabling the main module in Snapchat simultaneously during comparison. See [Snapchat investigation and test procedure](docs/snapchat-vdis-60.md).

## Troubleshooting and diagnostics

- If the appearance does not change, verify LSPosed scope and the exact supported firmware/camera APK. After selecting a profile, restart Camera.
- `profile_bridge_read` and `armed profile=...` confirm profile transport and hook installation. Native framework/HAL events are needed to verify effective stream routing; successful submission alone is not proof of image processing.
- If capture fails, select Original or disable the module. Collect a short log with the failing operation and avoid unrelated apps.

```sh
su -c "logcat -b main -v threadtime -T 1 SCEAudit:I '*:S'" > /sdcard/Download/SCE.txt
```

For capture failures, include CameraService, UniHAL, ChiX and MediaRecorder messages. Stop collection with Ctrl+C. Review logs before sharing.

## Build and release

JDK 21, Gradle 8.13, Android SDK/build-tools 36; Java source level 17, minSdk 30. The mutation allowlist is narrower than the APK installation range.

```sh
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
gradle :app:testDebugUnitTest :app:lintDebug :app:assembleRelease -PSNAP_EXPERIMENT=true
```

The PR workflow builds both APK variants when a PR targeting main opens, receives commits or reopens, runs unit tests and lint, then signs and verifies owner PR artifacts with 24-hour retention. New runs for the same PR cancel superseded runs. The release workflow runs its publishing job only when a PR is merged into main, checks out the exact merged commit from main, and cancels superseded release jobs. Direct pushes, draft status changes and PR description edits do not start new builds. Releases publish the primary SamsungCameraEnhancer APK, checksum and build provenance. Signing uses repository Actions secrets; no debug-signing fallback is used.

## Repository layout

- `app/`: LSPosed hooks, settings, diagnostics and adaptive/monochrome launcher resources.
- `app/src/snapExperiment/`: independent Snapchat experiment manifest and entry point.
- `docs/`: physical testing and investigation notes.
- `scripts/`: diagnostic collection tools.
- `.github/assets/`: original vector project identity and banner.

## License

Copyright © 2026 Igor (igorcv88). All rights reserved. See the [project's licensing terms](LICENSE) and [third-party notices](THIRD-PARTY-NOTICES.md). No proprietary Samsung, Snapchat or WhatsApp APKs or native libraries are redistributed.
