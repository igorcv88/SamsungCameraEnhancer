# SamsungCameraEnhancer

Experimental LSPosed module for Samsung camera processing. The opt-in ISP profile experiments are scoped to the audited Galaxy S25 Ultra build and cover front SDR video preview and recording. See the [investigation and physical test protocol](docs/front-video-experiment.md).

## Install and collect

1. Build with JDK 21, Android SDK 36 and Gradle 8.13 (`gradle :app:assembleDebug`), or download the officially signed 24-hour APK from the PR Actions artifact.
2. Enable the module in LSPosed, scope **only** Samsung Camera, Snapchat, and WhatsApp. Force-stop the apps before testing. No Android permissions are requested.
3. Run `scripts/collect-camera-audit.sh` in Termux with root and zip installed. Record the four requested front-camera samples under identical light, no effects. Keep recording for 15 seconds. Send only the diagnostic ZIP if comfortable.
4. Disable the module and restart the apps afterwards. The module logs to the local main logcat buffer under `SCEAudit`; it does not transmit or store data itself. The collector extracts this tag, not general system logs.

## Signals

- Camera open requests, session configuration (including dynamic-range profile when available).
- Sampled request **BUILD** (constructed, not necessarily used), **SUBMIT_OK** (first request in an accepted submission) and **RESULT** (TotalCaptureResult construction). Results are not proof of an individual pixel's processing. Capture results may not be exposed in vendor/native-only paths.
- Samsung Camera Core2 preview and recording callbacks verified in the supplied 17.0.00.43 APK, with paired request/result snapshots (frame/sequence identifiers). Standard Camera2 results also include paired request metadata.
- Allowlisted public and Samsung vendor tags from the exposed metadata keys; unavailable keys are not fabricated. Curves and numeric arrays are chunked; record IDs are process-local. No face rectangles, images, location, account data, file names or arbitrary metadata objects.
- Recorder configuration and video-only MediaCodec configuration.
- Samsung v4 Camera SDK method observations in Snapchat, when the classes and methods exist.
- Each process samples at most 100 samples per independent stream at 2-second intervals (a result sample may include a paired request) and at most 240 lifecycle/SDK/codec events. Restart each app to reset limits. Hook misses are visible as WARN/HOOK count=0. No dependence on obfuscated app classes for Camera2 hooks.

## Limits

A successful build does not validate runtime instrumentation. The Samsung native camera may use private/native paths that bypass these framework entry points. Vendor tags may be hidden by firmware; a missing tag is not equivalent to OFF. The SDK hooks are diagnostic and do not establish that the active path uses that SDK. No raw video or APKs from Samsung/Snapchat/WhatsApp are included. CI previews and releases now use the same configured official signing key. The old experimental debug APK may need to be uninstalled once if its certificate differs.

The front video experiment is intended for controlled A/B tests. Its color and motion on a physical device have yet to be validated.

## License

See [LICENSE](LICENSE). Third-party components remain subject to their own terms; see [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## CI and releases

Every open PR commit triggers tests, lint and release compilation. A new run cancels older runs for the same PR. Only owner-authored, same-repository PRs receive officially signed APKs (24-hour artifacts); fork PRs run checks without signing credentials. Gradle dependency and build caches are enabled; SDK installation is skipped when the required version is already available. Four repository Actions secrets are required: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`. Never store these in the repository. Missing secrets fail signing; no debug fallback. The signing step runs after Gradle, verifies the configured certificate, package/version, alignment and SHA-256, and removes temporary signing material.

Each push to main (including PR merges) triggers a serialized release, with stable tags starting at v0.5.0 and automatically advancing the patch. Manual dispatch on main is also available. Preview versionCode is one less than the next release code; previews within the same release cycle have equal code but distinct versionName including PR number and commit. Reruns reuse the tag for the same commit and never overwrite published assets. APK, checksum and build provenance are published together. Versioning is independent of the ISP experiment policy identifier in diagnostic logs. No claims of physical color parity are implied by release publication.

## Profile transport

The profile is stored in ordinary app-private preferences. A read-only ContentProvider call returns only the allowlisted profile enum to the verified Samsung Camera UID/package. No legacy New XSharedPreferences, world-readable storage, external file, or root bridge is used. On a failed call the camera stays stock. Settings controls do not claim LSPosed activation; confirm `profile_bridge_read` and `armed profile=...` in SCEAudit after restarting Camera. When upgrading from v0.5.0, select the desired profile again once: the old NSP-redirected store is intentionally not carried forward, and a fresh private store defaults to Original Samsung. No optical/cadence changes in this fix.
