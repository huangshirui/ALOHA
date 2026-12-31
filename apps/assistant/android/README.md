# ALOHA Assistant Android — Footprint validation build

This is the native host of the existing ALOHA Assistant, not a separate product,
PWA surface or LifeSpace identity. The Web bundle is still a local offline shell,
not an authenticated Assistant. No new production routing or deployment.

## Build and install / 编译与安装

Prerequisites: Git, Node 22.12+ (CI uses Node 22), npm 10.9.2, JDK 17,
Android SDK Platform 35 and Platform-Tools, Gradle 8.9. Android Studio's SDK
Manager can install the Android packages. Install Gradle 8.9 separately and
add its bin directory to PATH; there is no checked-in wrapper yet.

From the repository root on the validation branch:
```sh
npm install --legacy-peer-deps
npm exec -w @aloha/assistant -- vite build --config vite.android.config.ts --mode android
cd apps/assistant/android
gradle :app:testDebugUnitTest :app:assembleDebug
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

On Windows PowerShell use the same commands (ensure JAVA_HOME points to JDK 17,
ANDROID_HOME to the Android SDK, and gradle/adb are on PATH).
Enable Developer options/USB debugging on a test phone, approve the computer
and verify adb devices shows "device". Alternatively copy the APK to the phone
and explicitly allow installation from the chosen file manager. Keep the same
local debug signing key across updates; don't uninstall or clear app data to
fix a signing mismatch without first exporting data. The debug build is not
a production release. CI builds it and runs synthetic tests; CI does not
publish an installable artifact. No live data in CI or public repository.

## Native collection capabilities / 原生能力边界

- PositionSource: one selected adapter, passive reception and one active
  subscription, availability, request interval/duration and neutral observations
  with explicit source/provider, coordinates, coordinate system and timestamps.
  AndroidPositionSource implements Android LocationManager (GPS, NETWORK,
  PASSIVE, optional native fused provider). Native fused is not Google Play
  Services. No Amap/Google SDK, API key, or app INTERNET permission.
- MotionSource: low-power motion trigger abstraction; AndroidMotionSource uses
  significant-motion hardware if available. Motion cues can trigger the policy;
  absent sensors must not be treated as stationary evidence.
- BoundaryEvidence: software geofence/anchor with uncertainty-aware distance.
  This is not an OS geofence and cannot independently wake a suspended process.
  Future SDK geofence/activity transitions can provide supplementary motion
  evidence, and SDK positioning can replace the source without changing L0
  storage or the scheduler. Amap/Google adapters are not implemented or bundled.
- SamplingPolicy: ALOHA-owned, monotonic, configurable, passive-first. Recent
  accurate nonmock fixes suppress active probes; motion/fast movement shortens
  cadence; stationary evidence lengthens it. Prefer GPS when moving, native fused
  or network when stationary; on failure try remaining providers sequentially
  with bounded exponential backoff. No simultaneous active provider requests.
- Android API 31+ uses LocationRequest duration for system-enforced expiry;
  API 26–30 and legacy preset rely on scheduled removal. A best-effort inexact
  wakeup check supplements the 5 s handler tick while a session exists. OS idle
  throttling, lock-screen scheduling and vendor process management can delay it.
  No exact alarm permission, sustained wake lock or automatic start after kill.
- Raw L0 points are stored independently of policy eligibility, encrypted per
  record with Android Keystore AES-GCM in app-private SQLite. Basic validity,
  age and duplicate gates apply. No smoothing, destructive downsampling,
  cloud writes, map matching or POI inference.

## Runtime configuration / 实验参数

Footprint -> Experiment settings -> choose a preset -> edit JSON if desired ->
Save. Stop and wait for the previous session to finish before changing config
or exporting. Start a new session; config is snapshotted per session. No code
change, rebuild or reinstall for parameter/preset comparisons.

| Preset | Purpose |
| --- | --- |
| Balanced (V4 default) | 5 s derived minimum / 25 m target / 30 s moving target |
| V3 Balanced | Previous 0.4.0-dev policy for comparison |
| V2 Balanced | Previous 0.3.0-dev scheduling and motion state for comparison |
| Precise | 3 s / 15 m / 20 s |
| Economy | 10 s / 50 m / 60 s |
| V1 Enhanced | Original adaptive policy and parameters (0.2.0-dev reference); extra diagnostic writes in this build mean it is not an identical energy baseline |
| V1 Legacy | Previous old-API approximation, no wake check, no native fused |
| Continuous GPS | Active GPS reference, 5 s requested interval, no passive/motion/wake supplement |
| Passive only | No active probes |

A saved pre-V2 config without algorithmVersion loads as V1, and saved V2/V3 configs stay on their selected version. Select V4 Balanced explicitly after upgrading.
Current/last session and next preset are labelled independently. Select Edit current
to edit a custom JSON; import/export configuration JSON through the document
picker. Presets are frozen on starting a session; selecting a preset and saving
restores its defaults. JSON has strict key/type/range validation.

| Key | V4 default | Meaning |
| --- | --- | --- |
| algorithmVersion | 4 | 1 original, 2 delayed analysis, 3 independent provider retries, 4 bounded rechecks and context-aware quality |
| mode | ADAPTIVE | ADAPTIVE, CONTINUOUS_GPS, PASSIVE_ONLY |
| useGps / useNetwork / preferFused | true / true / true | Enable active source candidates; passive can still receive locations from these providers |
| useModernRequests / usePassive / useMotionSensor | true / true / true | Bounded API31+ requests, passive subscription, motion cue |
| wakeCheckSeconds | 120 | Best-effort check; 0 disables |
| movingSeconds / fastSeconds / stationarySeconds | 30 / 8 / 180 | Moving/fast/still freshness or derived time targets |
| lowPowerSeconds / chargingSeconds | 45 / 8 | Moving freshness/time targets |
| gpsProbeSeconds / networkProbeSeconds | 30 / 20 | Requested GPS / network or fused duration |
| intervalSeconds | 5 | Active request interval (2s while moving/charging if boost enabled) |
| highAccuracyM / accuracyM / coarseAccuracyM | 25 / 50 / 1000 | Accuracy strata in metres; not proof of credibility |
| freshSeconds / confirmationSeconds | 10 / 30 | Eligibility age and delayed confirmation window |
| maxLandSpeedMps / gapSeconds | 120 / 180 | Feasibility upper bound adjusted for accuracy; gap starts new segment; land mode, not aircraft |
| anchorRadiusM / stableSeconds / stableCount | 60 / 120 / 3 | Stationary spatial threshold (also accounts for uncertainty), span and count |
| movementCount / movementConfirmSeconds / fastSpeedMps | 2 / 5 / 8 | Movement evidence count/span; speed in m/s (supplementary) |
| minSampleSeconds / sampleDistanceM | 5 / 25 | Derived minimum interval and distance target |
| turnDegrees / simplifyToleranceM | 35 / 25 | Derived turn and local geometry correction thresholds |
| initialBackoffSeconds / maxBackoffSeconds / backoffMultiplier | 30 / 300 / 2 | Sequential failure backoff |
| lowBatteryPercent / respectPowerSave | 20 / true | Low-power threshold and system saver response |
| lowStationarySeconds / chargingStationarySeconds | 300 / 180 | Stationary freshness/time targets (V4 ignores chargingStationarySeconds) |
| boostCharging | true | Boost moving requests when plugged; no default stationary acceleration |
| motionEvidenceSeconds | 600 | V3 motion evidence TTL, separate from geometry gap; must cover largest stationary refresh + request + confirmation budget |
| motionRecheckSeconds / motionRecheckIntervalSeconds | 120 / 10 | Cue-driven low-power recheck window and cadence (low-battery cadence still respected) |
| motionGpsVerificationSignals / motionGpsVerificationMinSpacingSeconds | 2 / 15 | Spaced cues and a low-power check may permit a single GPS verification per recheck-window cooldown |
| providerHistorySeconds | 600 | Recent direct provider results used to rank low-power candidates |

### V2 analysis and collection / 第二版算法

- Accepted raw observations are stored immediately, unchanged. Invalid/stale
  and duplicate gates remain the original L0 admission rules. V2 evaluates
  fresh nonmock observations using an on-device bounded (max 256 candidates)
  weighted feasible-path window and a prior trusted anchor. Default 30s lag;
  5s evaluation cadence when scheduled; forced session-end/pressure decisions
  record incomplete confirmation windows. Precision is not ground truth.
  Long gaps create new segments rather than fabricated route links.
- Two recent consistent precise observations may provisionally satisfy freshness
  or a current probe. These hints are separate from delayed assessments and
  don't establish a movement state. Motion/stop confirmation uses spatial
  evidence and elapsed time; coarse points may provide coarse displacement
  evidence but cannot establish stationary by themselves. Sensor triggers are
  hints, not proof. Weak precise signal backs off sequential requests, capped
  at 300s by default. New code must be tested on device; background delivery
  and actual battery savings are not guaranteed.
- Derived precise-point selection uses temporal/distance targets, turning and
  local geometry correction. Mandatory endpoints/corrections can break minimum
  time. Streaming geometry correction is NOT a global RDP error bound, and
  gaps may exceed targets when no location is delivered. Coarse credible points
  remain separately identifiable. All accepted L0 points (including passive
  high-frequency callbacks) and diagnostic events remain stored/exported.
  This experiment does not throttle the passive subscription itself.
- Explicit diagnostics are always enabled in validation to support full replay;
  no switch for dropping raw data or disabling event history. All additions are
  encrypted in a separate SQLite table. Database version 1 -> 2 only creates
  the diagnostics table; existing fixes, Keystore alias and session reports are
  retained. Back up via full export before updating. Same application ID and
  signing key needed; downgrade to V1 APK is not supported after DB migration.
- The V2 eligible-path implementation is a bounded streaming candidate, not the
  full-session offline reference; it can mark correct fixes uncertain or admit
  bad ones. The device's correctness, motion classification, and battery
  impact require further experiments. Native source only; no SDK dependency.

### V3 adaptive acquisition / 第三版采集策略

- A geometry gap still breaks a path segment but no longer invalidates a nearby
  stationary anchor. Motion evidence expires on its own bounded timer; a
  compatible refresh extends it. A sensor cue starts a temporary low-power
  recheck, not a confirmed movement transition. Repeated spaced cues after a
  low-power check may justify bounded GPS verification (not in low-power mode).
- Unknown/stationary prefers available fused/network; moving/fast prefers GPS.
  Each enabled source has its own exponential failure backoff. Other sources'
  direct successes and passive coverage cannot reset that backoff. Recent
  successful low-power sources are ranked by reported accuracy and latency.
  A failed sequence tries other eligible sources before retrying a used one.
- A fresh, compatible, precise direct callback is usable for that request
  (even if its raw location was already received passively), not a guarantee
  of final credibility or physical GNSS use. Global freshness can also be
  satisfied by another callback. Such cancellation is not a source success
  or a failure. Cached pre-request fixes cannot establish a direct result.
  Probe diagnostics include selection reason, outcome, actual returned
  provider, quality/latency and per-source history; direct callbacks are
  logged separately, even if raw deduplication applies. Raw coordinates,
  delayed assessments, export scope, signing/application ID and DB schema
  remain unchanged. Device walking and stationary trials are required.
- Provider rankings are session-local, based on observed outputs, not presumed
  energy consumption. A native fused provider can itself use GNSS.

### V4 adaptive acquisition / 第四版采集策略

The four decision inputs are activity cues, spatial evidence, location quality
and source history, and energy state. A bounded location is not evidence that
a person is physically still; sensor cues are not reliable indoor/vehicle
classification. No additional permissions or sensor SDKs are introduced.
- The motion recheck uses a fixed deadline and at most three active requests
  (configurable); repeated cues do not extend it. A cooldown follows each
  episode, and bounded GPS verification has its own longer cooldown. Reliable
  displacement/fast GPS evidence can still trigger moving acquisition.
- Two independent, recent high-accuracy GPS callbacks can clear operational
  GPS cooldown and backoff streak, without rewriting consecutive active
  failure count or crediting active success. Single fixes, cached fixes,
  network/fused-only observations and own-probe echoes do not establish recovery.
  Fresh high-quality coverage suppresses unnecessary new probes.
- For derived analysis, a non-GPS point bracketed by two compatible slow,
  high-accuracy GPS observations is marked conflicting only when outside
  both time/uncertainty-adjusted reachable ranges. A very recent past pair can
  temporarily veto a scheduling hint, not finalize the trajectory. Rapid
  movement, unavailable GPS, ambiguous cases and all raw points remain
  represented; not a guarantee of ground truth.
- Coherent fresh high-speed GPS evidence allows early fast scheduling before
  delayed confirmation; fast confirmed state ages back to moving when speed
  evidence is stale. Fast mode uses a bounded longer GPS probe, minimum
  useful run window, shorter retry cap, and high-quality freshness target.
  A usable but below-target GPS result remains a usable result but incurs an
  operational cooldown to prevent rapid repeats. Power saver overrides the
  fast retry cap, minimum run boost and charging boost.
- Charging boosts only spatial MOVING/FAST, not bounded/unknown. It changes
  interval and target freshness, not guaranteed hardware accuracy. Native
  fused may use GNSS; source cost is a qualitative preference rather than
  calibrated device energy. Request duration/quantity, wakeups, diagnostics
  and actual system battery metrics must be compared in matched trials.
- Existing L0/diagnostics encrypted storage and full export retained. New
  per-probe state, energy/boost, recovery and backoff fields support replay.
  No new SDK, production route, service contract or schema migration.

| V4 addition | Default | Meaning |
| --- | --- | --- |
| motionRecheckCooldownSeconds | 180 | Cooldown following bounded cue episode |
| motionRecheckMaxProbes | 3 | Maximum active probes per cue episode |
| boundedGpsVerificationCooldownSeconds | 600 | Spacing for cue-based GPS verification |
| gpsConsistencyWindowSeconds / slowConsistencySpeedMps | 45 / 4 | Local high-quality slow-GPS conflict evidence |
| fastEvidenceSeconds | 60 | Fast speed evidence validity |
| fastGpsBackoffSeconds / fastGpsProbeSeconds / fastGpsMinRunSeconds | 60 / 45 / 15 | Fast mode GPS retry cap, max request, minimum useful run |
| chargingFastSeconds / chargingIntervalSeconds | 5 / 2 | Boost fast cadence and active request interval when moving and charging |

Timing targets are not delivery guarantees. For controlled comparisons, copy
Balanced, change one parameter, save, then start a new session. A new source
adapter still requires a new build.

## Validation procedure / 实机验证

1. Grant precise location and notifications (Android 13+), enable system
   location, enter Footprint, select V4 Balanced, tap Start again after permission
   prompts. Verify foreground notification and local record count increasing
   outdoors. Stop from app or notification; refresh, wait for "stopped",
   and confirm the count stays unchanged. Switch config, start another session.
2. On the same phone, run repeatable blocks: stationary 30 min and overnight;
   walk 20–30 min including stops; travel by vehicle as passenger; indoor/outdoor
   transition; navigation app running then stopped; airplane mode with system
   location on; charging/low power; screen locked; provider disabled; explicit
   stop, OS process kill and reboot (must not silently resume at this stage).
   Record approximate start/end, known stops and mode manually. Do not use the
   phone or interact with the test controls while driving.
3. Run V4 Balanced first, then V3 Balanced, V2 Balanced, V1 Enhanced, Continuous GPS and Passive only on comparable
   routes/conditions. Continuously recording, not recording at all, and
   passive-only are different controls. For battery compare matched 8–24 h
   blocks without USB/charging, same device/OS, screen, other usage, network,
   temperature and battery settings. Repeat each when practical, alternate
   order. Avoid low-battery or charging regime mixing in a matched comparison.
4. On vendor Android, first test default background protection, then test with
   the app's battery setting unrestricted and background activity allowed if
   available; document the setting explicitly. Do not assume vendor settings
   guarantee survival. This experiment needs user-visible FGS, not permanent
   background permission.
5. Export session reports after stopping. For route verification export reports
   + raw fixes via Android's document picker to an explicitly chosen private
   local destination. JSONL contains one object per line; kind=session contains
   frozen config + timestamps + metrics and checkpoints; kind=fix contains
   raw data (old raw records may lack kind/sessionId). kind=event contains
   schemaVersion=2 diagnostic rows: session start/end, provider availability,
   power, motion cue/state, wake checks, probe start/end, rejection,
   provisional support, fix assessment and sample selection. Events refer to
   sessionId and fixId/probeId where applicable. Raw records also contain
   reception elapsed time, age and active probe ID; active probe ID is
   subscription overlap, not proof of causal provider attribution. Parse all
   rows by kind and join by ID, not by file order. Interrupted sessions can
   lack final assessments. Export includes all sessions/observations/events,
   is plaintext,
   and must be protected; report-only excludes coordinates. Do not put either
   in a public PR, CI or issue. Export is not a backup/restore system.
6. Interpret metrics: accepted/good/passive-only candidate counts, accuracy
   counts <=25 m and <=100 m, longest reception gap including first/trailing
   gaps, provider availability, active subscription estimate, probes/motion
   signals/wake checks, battery start/end and charging flag. Active time is
   NOT actual GNSS hardware-on time or energy. Passive attribution is a
   conservative heuristic, not proof of which app caused a fix. Checkpoints
   every ~30 s when the service is executing; unexpected kill can leave
   incomplete last report. Compare manual route coverage and actual missing
   stretches from raw fixes; a low interval alone does not prove coverage.

Provisional targets (not measured): extra drain <=2 percentage points/day
ideal, 2–4 for review; high route coverage and no unexplained prolonged gaps.
Do not assert a winning algorithm until matched device tests pass. Use actual
elapsed time and report battery deltas; battery percentage is coarse.

## Remaining boundaries

No real device verification, production authentication/transport, native-Web
record bridge, cloud sync, maps, stop inference, reboot auto-resume or
long-term backup/recovery yet. A foreground service can be killed by OS or
vendor policy. No real personal data in automated fixtures or logs.

## V5 (0.6.0-dev) L0 validation / 原始采集验证

V5 Balanced targets 15 s while moving (5 s request interval). Prefer high
accuracy during movement, with a 15 s minimum direct GPS probe, bounded
maximum and existing per-provider retry rules. An optional cumulative step
counter (Activity Recognition permission on Android 10+) or repeated
position shifts with recent motion evidence may open one bounded early
GPS opportunity; no motion classification is asserted by a step alone.
Low-power mode and provider backoff still apply. Stationary charging
does not boost sampling. V4 is retained for comparison.

New configuration JSON fields: movingGpsMinRunSeconds (15),
preferHighAccuracyMoving (true), passiveIntervalSeconds (5),
useStepCounter (true), stepBatchSeconds (10), stepEpisodeIdleSeconds (60),
stepEpisodeMinSteps (5), discoveryWindowSeconds (60),
discoveryGpsCooldownSeconds (180), discoveryDisplacementM (25),
useGnssStatus (true), gnssStatusIntervalSeconds (10).
GPS satellite-status summaries are collected only inside an active GPS
probe; they are not raw GNSS measurements or a separate GNSS request.
Step counter deliveries and GNSS summaries are exported as kind=event;
raw fix schemaVersion=2 adds optional speed/bearing/vertical/time
uncertainties and schedulingAdmission. Structurally valid stale and
missing-accuracy fixes are retained without driving the policy. Identical
fix deliveries share a raw ID, with distinct callback provenance recorded.
No L1 reconstruction or background restart change.

Validation signing / 测试签名: package remains org.aloha.assistant.
The isolated Android debug workflow can use repository Actions secrets
ALOHA_ANDROID_TEST_KEYSTORE_B64 (base64 of a private PKCS12 keystore with
alias aloha-test) and ALOHA_ANDROID_TEST_KEYSTORE_PASSWORD (same key/store
password). The repository owner must create and retain the dedicated
keystore securely, outside source control; never put a private key or
password in code, artifacts, issues or chat. With both secrets configured
the workflow re-signs and verifies the APK with the same certificate.
When neither is configured it warns and uses an ephemeral debug signature.
An already-installed APK with a different certificate still requires
export and uninstall once; export is not import/restore. Do not reuse
production signing credentials for this validation branch.

## V6 (0.7.0-dev) L0 acquisition / 原始采集优化

V6 Balanced is the fresh-install default. Explicitly select V6 Balanced after
upgrading; V5 Balanced and previous algorithm presets remain available.
No L1 route correction, automatic background recovery, external provider SDK
or changes to production are included.

| New or affected configuration | V6 default | Meaning |
| --- | --- | --- |
| enforcePassiveInterval | true | App-side admission of unique eligible passive callbacks, before raw storage |
| passiveIntervalSeconds | 5 | Minimum elapsed receipt spacing per source/provider/coordinate system; 0 disables application throttling |
| stepGpsFailureThreshold | 2 | Consecutive GPS backoff streak before adding step-only discovery cooldown |
| stepGpsMaxCooldownSeconds | 900 | Maximum extra step-only cooldown; must be no less than discoveryGpsCooldownSeconds |

The default step-only wait after unsuccessful GPS probes grows to 360 s,
720 s, then 900 s (from the existing 180 s discovery cooldown). Credible
corroborated position shifts can bypass this extra gate, but not the shared
discovery cooldown, independent GPS retry gate, or low-power restrictions.
Confirmed movement/fast motion and normal low-power fallback are not limited
by the step-only gate. Direct usable GPS success or two independent compatible
high-quality passive GPS fixes clear the additional gate, without rewriting
past active attempt statistics.

The passive gate does not affect direct active callbacks or duplicate-receipt
attribution. Structurally valid but unschedulable raw records are retained as
before; no stored coordinates are altered. Reports contain received, stored
and rate-limited passive counts (duplicates/rejections explain other gaps),
with cumulative summary events at checkpoints. For an unrestricted passive
comparison, set enforcePassiveInterval=false and passiveIntervalSeconds=0.
No new periodic wakeup or per-throttled-callback disk write is added.

Power diagnostics distinguish battery threshold, Android power-save mode and
effective algorithm low-power mode. Reports and full JSONL exports also
include OS process exit records when Android API 30+ provides them, captured
on next app open/export. PID/time association is a candidate, not proof of
causality; missing records or an unsupported query cannot establish a kill
reason. History is bounded by OS availability and local app storage persists
only until data clear/uninstall. Recording remains user-initiated.

## V7 (0.8.0-dev) information-demand validation / L1 V1

Select **V7 信息需求** explicitly after upgrade; V6 Balanced is still a
comparison preset and existing saved configurations are not silently changed.
The same app identity, encrypted database, explicit recording and export
boundary remain. No production deployment or external location SDK.

V7 separates causal acquisition evidence, source cost/quality priors, global
and per-source cooldowns, and immutable L0 admission. Eligible callbacks feed
acquisition even if not admitted to L0. Request costs are proxies, not mAh.
The GPS hourly request budget is soft: critical demands may exceed it.
Runtime diagnostics record delayed execution, receiver/deadline and power
state; no unconditional wake lock, kill/reboot restart or guarantee of OS
delivery. V6 and earlier acquisition behavior remains selectable.

V7 public experimental targets (seconds/meters):

- routeSpacingM=50, routeMaxSeconds=30: distance and maximum route observation interval.
- stopBoundarySeconds=120, stopConfirmSeconds=300, v7StationaryCheckSeconds=150.
- v7MaxUncertaintyM=75, v7PassiveGraceSeconds=10.
- v7GlobalBackoffSeconds=60, v7GlobalMaxBackoffSeconds=900.
- v7GpsBudgetSecondsPerHour=300, v7ChargingGpsBudgetSecondsPerHour=900.
- v7RuntimeGapSeconds=300. OS alarm delivery remains best effort.

After stopping, export all L0 as before, or independently export **L1 V1 JSON**
and **L1 V1 HTML**. The latter is an offline coordinate plot and timeline;
no external map calls, road snapping or POI lookup. L1 V1 reconstructs each
session independently; stops use bounded spatial clusters and observed
boundaries, moves resample observed polylines with explicit interpolated flags
and source fix IDs, and gaps are explicit dashed connectors (no interpolation
across them). Environment and transport labels are conservative candidates,
not confirmed facts. Unknown/place null is intentional. Raw data remains
unchanged. The local derivation is for validation, not a server/cloud contract.
Synthetic unit tests cover passive supply, global backoff, admission, stop,
movement, turn preservation, and gap boundaries. Real-device efficacy and
battery use remain unverified until tested.

### Perception V1 sync (0.10.0-dev candidate)
This native-only network path is opt-in; Assistant WebView still blocks all
network requests. Configure the HTTPS root, assigned source ID and device
bearer using Footprint → 云同步设置. Never enter the owner's token on the
device. First activation does not upload earlier observations. SQLite v4 adds
only delivery state; existing encrypted observations and local L1 export are
unchanged. The pending batch survives process restart with the same capture
ID and is ACKed only after durable Accepted. Periodic sync is best-effort,
not an exact alarm; pause or force-stop may delay work. Check latest accepted
and archive status independently. Do not uninstall to fix signing issues.
