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
  adaptive bounded request policy, significant-motion sensor when available, and
  session diagnostics. This remains an unverified experimental battery strategy.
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
decryption/read/export UI, cloud sync, boot recovery,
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

## Footprint risk-first experiment

The pure SamplingPolicy uses elapsed time, not wall-clock. Passive requests remain
subscribed; a recent sufficiently accurate point suppresses further active probes.
Only passive callbacks while our active subscription is off (with a 5 s guard)
are counted as passive-only; that is not proof of which app caused a fix.
GPS probes are capped at 30 s and network probes at 20 s in the scheduler;
on failure alternate available providers with backoff. Good observations end
a probe after at least 5 s. Movement evidence uses accuracy-aware anchor distance
or speed, and optional significant-motion hardware wakes the policy; 3 stable
observations spanning 2 minutes permit stationary mode. This is a software
anchor, not an OS geofence. Charging and low-power mode change freshness targets.
All eligible L0 points are stored independently of whether policy uses them.

The 5 s handler tick is not a wakeup alarm; deep sleep can delay ticks, even
probe removal. No wake lock is requested; the measured active subscription time
is a proxy, not GPS hardware-on time or power. Significant-motion availability
and delivery, indoor provider behavior, screen-off gap and duty cycle require
physical-device validation. No claim of continuous recovery on reboot/kill.
Read/export, persistent session metrics and hardware geofencing remain pending.

Suggested device matrix: compare baseline vs adaptive on the same device and
settings; stationary overnight, walking, driving, navigation running and ending,
indoor/outdoor transitions, low battery/charging, airplane mode, screen off,
provider disabled and explicit stop. Record total session/active-request time,
accepted and passive-only counts, longest reception gap, manual route coverage,
and device battery drain versus a comparable control. A provisional goal is
extra drain <=2 percentage points/day (2–4 acceptable for review), not measured.
Do not publish real routes, coordinates or logs to the public repository.
