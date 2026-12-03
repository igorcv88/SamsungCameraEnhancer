# SamsungCameraEnhancer

Experimental LSPosed module for diagnosing camera processing differences on Samsung devices. The initial version is **read-only**: no filters, no camera or encoder parameter changes, no HAL patch, no root commands inside the module. This is not a camera-quality enhancement yet.

## Install and collect

1. Build with JDK 21, Android SDK 36 and Gradle 8.13 (`gradle :app:assembleDebug`), or download the signed debug APK from the PR Actions artifact.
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

A successful build does not validate runtime instrumentation. The Samsung native camera may use private/native paths that bypass these framework entry points. Vendor tags may be hidden by firmware; a missing tag is not equivalent to OFF. The SDK hooks are diagnostic and do not establish that the active path uses that SDK. No raw video or APKs from Samsung/Snapchat/WhatsApp are included. This debug artifact uses the CI debug signing key; subsequent builds may require uninstalling the old debug APK if keys differ.

The module is intended for controlled experiments, not continuous use. No planned color transformation should be implemented before collecting comparative capture evidence.

## License

See [LICENSE](LICENSE). Third-party components remain subject to their own terms; see [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).
