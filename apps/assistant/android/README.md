# ALOHA Assistant Android — initial development baseline

This is a native host of the existing Assistant, not a separate product, PWA
surface, or LifeSpace application. The Android build uses the same Vue source.
The first native module is Footprint (足迹).

## Local build

Prerequisites: JDK 17, Android SDK 35, Gradle 8.9, repository Node/npm baseline.
A Gradle wrapper and signing/release configuration are not yet included.

From repository root:

```sh
npm install --legacy-peer-deps
npm exec -w @aloha/assistant -- vite build --config vite.android.config.ts --mode android
cd apps/assistant/android
gradle :app:testDebugUnitTest :app:assembleDebug
```

The debug APK is under app/build/outputs/apk/debug/. Generated assets and
build output must not be committed. Do not use a production account or real
personal data in automated tests.

## What this initial code contains

- Bundled Assistant Web source using a separate Vite config; no service worker.
- Android WebView local asset origin; external navigation and network requests
  blocked; no JavaScript bridge or embedded credentials.
- Native Footprint screen with explicit start/stop and local record count.
- User-visible location foreground service, passive provider and a provisional
  active request baseline (30 s / 25 m). Not an optimized battery strategy.
- App-private SQLite store with Android Keystore AES-GCM per record; location
  payload, times, source and accuracy encrypted; random record ID as AAD.
  No backup, cloud upload, automatic eviction or destructive migration.
- Synthetic unit tests for basic quality gates.

## Deliberate limits / next steps

The bundled UI is an offline **shell**, not a working authenticated Assistant:
the existing Web API relies on a same-origin authenticated Gateway. Establish
a reviewed native authentication/transport boundary before enabling network.
The existing online PWA's authenticated navigation/cache rules are unchanged.

No generic native bridge, unified Web/native record adapter, Web offline capture,
decryption/read/export UI, cloud sync, boot recovery, adaptive duty cycling,
maps, stop inference, device integration or account switching yet.
This local-only single-device experiment is not a long-term authoritative store.
Do not use it for irreplaceable data until export, recovery and read-back are
implemented and verified. Uninstall, data clearing or Keystore loss can make
unsynced data unrecoverable.

Start is foreground/user initiated and requires precise location and notification
permission (where applicable); explicit stop, OS kill or reboot does not
automatically restart this baseline. Validate screen-off behavior, permission
changes, storage failure, location-provider loss, stop races and battery impact
on a physical device before expanding scope. No real-world validation claimed.
