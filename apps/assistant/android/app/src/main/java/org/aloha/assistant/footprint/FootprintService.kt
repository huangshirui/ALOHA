package org.aloha.assistant.footprint

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import org.aloha.assistant.MainActivity
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

/** All policy, provider subscriptions, storage and session measurements use one worker. */
class FootprintService : Service() {
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private lateinit var store: FootprintStore
    private lateinit var capture:CaptureV1
    private lateinit var config: ExperimentConfig
    private lateinit var policy: SamplingPolicy
    private lateinit var position: PositionSource
    private lateinit var motion: MotionSource
    private var contextSource:AndroidContextSource?=null
    private var lastContextHint=Long.MIN_VALUE/2
    private lateinit var stepSource:AndroidStepSource
    private lateinit var stepEvidence:StepEpisodeEvidence
    private var stepCount=0L
    private var stepStatus="disabled"
    private var gnssCount=0L
    private var retainedUnschedulable=0L
    private val recentIds=LinkedHashMap<String,String>()
    private val receiptKinds=LinkedHashMap<String,MutableSet<Boolean>>()
    private lateinit var spatial: BoundaryEvidence
    private lateinit var sessionId: String
    private lateinit var analysis: TraceAnalysis
    private lateinit var traceMotion: TraceMotion
    private lateinit var sampler: TraceSampler
    private var confirmedPrecise=0L
    private var confirmedCoarse=0L
    private var uncertain=0L
    private var selected=0L
    private var diagnosticCount=0L
    private data class PowerSnapshot(val level:Int,val charging:Boolean,val low:Boolean,
        val systemPowerSave:Boolean,val belowThreshold:Boolean)
    private var lastPower: PowerSnapshot?=null
    private lateinit var passiveGate:PassiveIntervalGate
    private lateinit var v7Admission:V7Admission
    private var v7NotStored=0L
    private var v7PendingEnd:Pair<TraceCandidate,String>?=null
    private var v7LastEval=0L
    private var v7LastUptime=0L
    @Volatile private var v7WakeDue=0L
    private var systemStateKey=""

    private var passiveReceived=0L
    private var passiveRateLimited=0L
    private var passiveStored=0L
    private var stepGpsSuppressed=0L
    private var lastPassiveSummary=0L
    private var lastPowerCheck=0L
    private var lastMotion=SamplingPolicy.Motion.UNKNOWN
    private var activeIntervalMs=0L

    @Volatile private var collecting = false
    private val recent = LinkedHashSet<String>()
    private var active = SamplingPolicy.Request.PASSIVE
    private var activeSince = 0L
    private var activeMs = 0L
    private var activeLimit: Long? = null
    private var lastActiveEnd = 0L
    private var started = 0L
    private var startedEpoch = 0L
    private var accepted = 0L
    private var rejected = 0L
    private var passiveOnly = 0L
    private var good = 0L
    private var within25 = 0L
    private var within100 = 0L
    private var probes = 0L
    private var motionSignals = 0L
    private var wakeChecks = 0L
    private var lastAccepted: Long? = null
    private var maxGapMs = 0L
    private var startBattery = -1
    private var everCharging = false
    private var lastCheckpoint = 0L
    private var available = emptySet<SamplingPolicy.Request>()
    private var wakeIntent: PendingIntent? = null

    private val ticker = object : Runnable {
        override fun run() {
            if (!collecting) return
            evaluate()
            if (collecting) handler.postDelayed(this, if(::config.isInitialized && config.algorithmVersion>=8 && ::policy.isInitialized && policy.motion in setOf(SamplingPolicy.Motion.MOVING,SamplingPolicy.Motion.FAST)) 2_000 else 5_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        sessionOpen = true
        worker = HandlerThread("footprint-writer").apply { start() }
        handler = Handler(worker.looper)
        store = FootprintStore(this)
        capture=CaptureV1(store)
    }
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            collecting = false
            state = "stopping"
            stopSelf()
            return START_NOT_STICKY
        }
        if (collecting) return START_NOT_STICKY
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            fail("permission_required")
            return START_NOT_STICKY
        }
        try {
            startForeground(1, notification())
            collecting = true
            state = "collecting"
            diagnostics = "Starting session..."
            handler.post {
                if (!collecting) return@post
                try {
                    config = ExperimentConfig.load(this)
                    started = SystemClock.elapsedRealtime()
                    startedEpoch = System.currentTimeMillis()
                    startBattery = battery().first
                    sessionId = UUID.randomUUID().toString()
                    policy = SamplingPolicy(started, config)
                    passiveGate=PassiveIntervalGate(config)
                    v7Admission=V7Admission(config)
                    analysis=TraceAnalysis(config)
                    traceMotion=TraceMotion(config)
                    sampler=TraceSampler(config)
                    diagnostic("session_start") { put("config",config.json());put("algorithmVersion",config.algorithmVersion);if(config.algorithmVersion>=6) put("processPid",android.os.Process.myPid()) }
                    spatial = SpatialEvidence(config.anchorRadiusM)
                    lastActiveEnd = started - 5_000
                    position = AndroidPositionSource(requireNotNull(getSystemService(LocationManager::class.java)),
                        handler, config, ::receive, ::evaluate, ::receiveGnss)
                    motion = AndroidMotionSource(requireNotNull(getSystemService(SensorManager::class.java)), handler) { observedNanos ->
                        if (collecting) {
                            motionSignals++
                            val now=SystemClock.elapsedRealtime()
                            policy.motionSignal(now)
                            diagnostic("motion_signal") { if(config.algorithmVersion>=5) put("observedElapsedRealtimeNanos",observedNanos); if(config.algorithmVersion>=4) put("decisionState",decisionState(now)) }
                            if(config.algorithmVersion>=2) traceMotion.hint()
                            evaluate()
                        }
                    }
                    if(config.algorithmVersion>=8 && config.mode==ExperimentConfig.Mode.ADAPTIVE) {
                        contextSource=AndroidContextSource(this,handler) { event ->
                            if(collecting) {
                                val now=SystemClock.elapsedRealtime()
                                diagnostic("context_event") { put("signal",event) }
                                if(now-lastContextHint>=15_000) {
                                    lastContextHint=now
                                    policy.motionSignal(now)
                                    evaluate()
                                }
                            }
                        }
                        diagnostic("context_availability") { put("registered",runCatching { contextSource!!.start() }.isSuccess) }
                    }
                    if (config.mode != ExperimentConfig.Mode.CONTINUOUS_GPS) position.startPassive()
                    if (config.useMotionSensor && config.mode == ExperimentConfig.Mode.ADAPTIVE) motion.arm()
                    if(config.algorithmVersion>=5 && config.useStepCounter && config.mode==ExperimentConfig.Mode.ADAPTIVE) {
                        stepEvidence=StepEpisodeEvidence(config)
                        stepSource=AndroidStepSource(requireNotNull(getSystemService(SensorManager::class.java)),handler,config,::receiveStep)
                        stepStatus=when {
                            Build.VERSION.SDK_INT>=29 && checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION)!=PackageManager.PERMISSION_GRANTED -> "permission_denied"
                            !stepSource.available -> "unavailable"
                            stepSource.start() -> "registered"
                            else -> "registration_failed"
                        }
                        diagnostic("step_sensor_availability") { put("status",stepStatus) }
                    }
                    if (config.wakeCheckSeconds > 0 && config.mode == ExperimentConfig.Mode.ADAPTIVE) {
                        FootprintWakeReceiver.callback = { done ->
                            val received=SystemClock.elapsedRealtime()
                            val scheduled=v7WakeDue
                            // Rearm before posting work so a delayed handler cannot break the alarm chain.
                            if(config.algorithmVersion>=7) runCatching { scheduleWake() }
                            val posted = handler.post {
                                try {
                                    if (collecting) {
                                        wakeChecks++
                                        diagnostic("wake_check") {
                                            if(config.algorithmVersion>=7) {
                                                put("scheduledElapsedMs",scheduled);put("receiverElapsedMs",received)
                                                put("algorithmElapsedMs",SystemClock.elapsedRealtime())
                                            }
                                        }
                                        evaluate()
                                        if(config.algorithmVersion<7) scheduleWake()
                                    }
                                } catch (_: Exception) { fail("wake_check_failed") } finally { done() }
                            }
                            if (!posted) done()
                        }
                        wakeIntent = PendingIntent.getBroadcast(this, 0, Intent(this, FootprintWakeReceiver::class.java),
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                        scheduleWake()
                    }
                    ticker.run()
                } catch (_: Exception) { fail("start_failed") }
            }
        } catch (_: Exception) { fail("start_failed") }
        return START_NOT_STICKY
    }

    private fun scheduleWake() {
        if (!collecting) return
        wakeIntent?.let {
            v7WakeDue=SystemClock.elapsedRealtime() + config.wakeCheckSeconds * 1000L
            getSystemService(AlarmManager::class.java)?.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,v7WakeDue,it)
        }
    }
    private fun battery(): Pair<Int, Boolean> {
        val b = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val charging = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return (if (level >= 0 && scale > 0) level * 100 / scale else -1) to charging
    }

    /** Estimated subscription duration, capped by the OS request expiry on API 31+. */
    private fun currentActiveMs(now: Long): Long = if (active == SamplingPolicy.Request.PASSIVE) 0
        else (now - activeSince).coerceAtLeast(0).let { elapsed -> activeLimit?.let { minOf(elapsed, it) } ?: elapsed }

    private fun evaluate() {
        if (!collecting || !::position.isInitialized) return
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                fail("permission_required")
                return
            }
            val now = SystemClock.elapsedRealtime()
            if(config.algorithmVersion>=7) {
                val uptime=SystemClock.uptimeMillis()
                val elapsed=now-v7LastEval
                if(v7LastEval>0 && elapsed>config.v7RuntimeGapSeconds*1000L) diagnostic("runtime_gap") {
                    put("fromElapsedMs",v7LastEval);put("toElapsedMs",now)
                    put("fromEpochMs",System.currentTimeMillis()-elapsed);put("toEpochMs",System.currentTimeMillis())
                    put("estimatedSleepMs",(elapsed-(uptime-v7LastUptime)).coerceAtLeast(0))
                }
                v7LastEval=now;v7LastUptime=uptime
                val pm=getSystemService(PowerManager::class.java)
                val interactive=pm?.isInteractive==true
                val idle=pm?.isDeviceIdleMode==true
                val exempt=pm?.isIgnoringBatteryOptimizations(packageName)==true
                val key="$interactive/$idle/$exempt"
                if(key!=systemStateKey) {
                    systemStateKey=key
                    diagnostic("runtime_power") { put("interactive",interactive);put("deviceIdle",idle);put("batteryOptimizationExempt",exempt) }
                }
            }
            val (level, charging, low) = power(now)
            everCharging = everCharging || charging
            if(config.algorithmVersion>=2) {
                analysis.evaluate(now).forEach { handleDecision(it,now) }
                traceMotion.expire(now)
                if(config.algorithmVersion<7 || policy.v7==null) policy.setMotion(traceMotion.state)
            }
            if(policy.motion!=lastMotion) {
                diagnostic("motion_state") { put("from",lastMotion.name);put("to",policy.motion.name) }
                lastMotion=policy.motion
            }
            val discovered=position.available()
            if(discovered!=available) {
                diagnostic("providers") { put("available",org.json.JSONArray(discovered.map { it.name })) }
                available=discovered
            }
            val desired = policy.tick(now, charging, low, SamplingPolicy.Request.GPS in available,
                SamplingPolicy.Request.NETWORK in available, SamplingPolicy.Request.FUSED in available)
            if (desired != active) {
                if (active != SamplingPolicy.Request.PASSIVE) {
                    position.stopActive()
                    val duration=currentActiveMs(now)
                    activeMs += duration
                    diagnostic("probe_end") {
                        put("probeId",probes);put("request",active.name);put("estimatedRequestMs",duration)
                        if(config.algorithmVersion>=7) put("wallRequestMs",now-activeSince)
                        put("failedAttempts",policy.failureCount);put("nextProbeElapsedMs",policy.nextProbeAt)
                        if(config.algorithmVersion>=3) {
                            put("result",policy.lastResult?.outcome)
                            put("directProvider",policy.lastResult?.actualProvider ?: JSONObject.NULL)
                            put("directAccuracyM",policy.lastResult?.accuracyM ?: JSONObject.NULL)
                            put("directLatencyMs",policy.lastResult?.latencyMs ?: JSONObject.NULL)
                            put("providerHistory",providerHistory())
                        }
                        if(config.algorithmVersion>=4) put("decisionState",decisionState(now))
                    }
                    lastActiveEnd = now
                }
                active = SamplingPolicy.Request.PASSIVE
                if (desired != SamplingPolicy.Request.PASSIVE && collecting) {
                    val duration = policy.durationMs(desired)
                    val interval = if(config.algorithmVersion>=7 && config.mode==ExperimentConfig.Mode.ADAPTIVE) config.intervalSeconds else if (charging && config.mode == ExperimentConfig.Mode.ADAPTIVE &&
                        (if(config.algorithmVersion>=4) policy.chargingBoost(now,charging,low)
                        else config.algorithmVersion==1 || (config.boostCharging && !low && policy.motion!=SamplingPolicy.Motion.STATIONARY)))
                        minOf(if(config.algorithmVersion>=4) config.chargingIntervalSeconds else 2, config.intervalSeconds)
                        else config.intervalSeconds
                    position.startActive(desired, interval * 1000L, duration)
                    active = desired
                    activeSince = now
                    activeLimit = duration.takeIf { config.useModernRequests && Build.VERSION.SDK_INT >= 31 }
                    probes++
                    activeIntervalMs=interval*1000L
                    diagnostic("probe_start") {
                        put("probeId",probes);put("request",desired.name);put("intervalMs",activeIntervalMs)
                        put("durationMs",duration ?: JSONObject.NULL);put("motion",policy.motion.name)
                        put("failedAttempts",policy.failureCount)
                        if(config.algorithmVersion>=3) { put("selectionReason",policy.selectionReason);put("providerHistory",providerHistory()) }
                        if(config.algorithmVersion>=4) { put("decisionState",decisionState(now));put("chargingBoost",policy.chargingBoost(now,charging,low)) }
                    }
                }
            }
            publish(now, level, false)
        } catch (_: Exception) { fail("provider_or_checkpoint_failed") }
    }

    private fun receiveGnss(observation:GnssObservation) {
        if(!collecting || active!=SamplingPolicy.Request.GPS) return
        runCatching {
            gnssCount++
            diagnostic("gnss_observation") {
                put("probeId",probes);put("source","android-gnss-status");put("statusKind",observation.kind)
                put("observedElapsedRealtimeNanos",observation.observedNanos)
                observation.visible?.let { put("visibleSatellites",it) }
                observation.used?.let { put("usedSatellites",it) }
                observation.meanCn0DbHz?.let { put("meanCn0DbHz",it) }
                observation.firstFixMs?.let { put("firstFixMs",it) }
            }
        }.onFailure { fail("storage_failed") }
    }
    private fun receiveStep(observation:StepObservation) {
        if(!collecting) return
        runCatching {
            stepCount++
            diagnostic("step_counter") {
                put("source","android-step-counter");put("sensorName",observation.sensorName)
                put("observedElapsedRealtimeNanos",observation.observedNanos);put("cumulativeCount",observation.count)
            }
            val now=SystemClock.elapsedRealtime()
            if(stepEvidence.accept(observation.count,observation.observedNanos/1_000_000,now)) {
                if(policy.discoveryHint(now,"step_episode")) {
                    diagnostic("discovery_hint") { put("reason","step_episode");put("decisionState",decisionState(now)) }
                    evaluate()
                } else if(config.algorithmVersion>=6 && now<policy.nextStepDiscoveryAt()) {
                    stepGpsSuppressed++
                    diagnostic("step_gps_suppressed") { put("decisionState",decisionState(now)) }
                }
            }
        }.onFailure { fail("storage_failed") }
    }

    private fun receive(point: Observation, passive: Boolean) {
        if (!collecting) return
        val now = SystemClock.elapsedRealtime()
        capture.received(point)
        if(passive) passiveReceived++
        val age = SystemClock.elapsedRealtimeNanos() - point.elapsedNanos
        val v5=config.algorithmVersion>=5
        val reason=if(v5) FixQuality.v5SchedulingReason(point,age) else null
        if (if(v5) !FixQuality.validCoordinate(point.latitude,point.longitude)
            else !FixQuality.accepts(point.latitude, point.longitude, point.accuracyM, age)) {
            rejected++
            runCatching { diagnostic("fix_rejected") { put("reason","invalid_or_stale");put("provider",point.provider);put("ageMs",age/1_000_000) } }
                .onFailure { fail("storage_failed") }
            return
        }
        val key = if(v5) "${point.source}:${point.provider}:${point.elapsedNanos}:${point.epochMs}:${point.latitude}:${point.longitude}:${point.accuracyM}"
            else "${point.source}:${point.provider}:${point.elapsedNanos}"
        val duplicate = key in recent
        if (duplicate && !v5 && (config.algorithmVersion<3 || passive || active==SamplingPolicy.Request.PASSIVE)) return
        try {
            if(policy.v7==null && !duplicate && !passiveGate.allow(point,passive,now,reason==null)) {
                passiveRateLimited++
                return
            }
            val id = recentIds[key] ?: UUID.randomUUID().toString()
            val independent = passive && active == SamplingPolicy.Request.PASSIVE && now - lastActiveEnd >= 5_000
            val power=power(now)
            val candidate=TraceCandidate(id,point,now,age/1_000_000,independent,
                probes.takeIf { active!=SamplingPolicy.Request.PASSIVE },power.charging,power.low,
                !passive && active!=SamplingPolicy.Request.PASSIVE)
            if(duplicate) {
                if(v5 && receiptKinds.getOrPut(key){mutableSetOf()}.add(passive)) diagnostic("fix_receipt") {
                    put("fixId",id);put("passiveCallback",passive);put("activeProbeId",candidate.probeId ?: JSONObject.NULL)
                }
                if(reason==null && !passive && active!=SamplingPolicy.Request.PASSIVE) { attributeDirect(candidate,duplicate=true);evaluate() }
                return
            }
            var v7Keep=true
            if(policy.v7!=null && reason==null && !point.mock) {
                if(point.accuracyM>config.accuracyM || analysis.compatiblePrecise(candidate))
                    policy.observeV7(candidate)
                v7Keep=v7Admission.allow(candidate,policy.v7!!.evidence.motion(now))
            }
            val raw = JSONObject().apply {
                put("schemaVersion", if(v5) 2 else 1)
                put("kind", "fix")
                put("id", id)
                put("sessionId", sessionId)
                put("observedAtEpochMs", point.epochMs)
                put("receivedAtEpochMs", System.currentTimeMillis())
                put("receivedElapsedMs", now)
                put("ageMs", age/1_000_000)
                put("activeProbeId",candidate.probeId ?: JSONObject.NULL)
                put("receivedZoneId", ZoneId.systemDefault().id)
                put("elapsedRealtimeNanos", point.elapsedNanos)
                put("source", point.source)
                put("provider", point.provider)
                put("coordinateSystem", point.coordinateSystem)
                put("latitude", point.latitude)
                put("longitude", point.longitude)
                put("accuracyM", point.accuracyM.takeIf { it.isFinite() && it>=0 }?.toDouble() ?: JSONObject.NULL)
                if(v5) {
                    put("schedulingAdmission",reason ?: "eligible")
                    if(policy.v7!=null) put("v7AdmissionReason",v7Admission.reason)
                    point.speedAccuracyMps?.let { put("speedAccuracyMps",it) }
                    point.bearingAccuracyDeg?.let { put("bearingAccuracyDeg",it) }
                    point.verticalAccuracyM?.let { put("verticalAccuracyM",it) }
                    point.elapsedTimeUncertaintyNanos?.let { put("elapsedTimeUncertaintyNanos",it) }
                }
                put("isMock", point.mock)
                put("passiveCallback", passive)
                if(config.algorithmVersion>=3) put("directActiveCallback",candidate.directActive)
                put("independentPassiveCandidate", independent)
                point.altitudeM?.let { put("altitudeM", it) }
                point.speedMps?.let { put("speedMps", it) }
                point.bearingDeg?.let { put("bearingDeg", it) }
            }
            if (!collecting) return
            if(!v7Keep) {
                v7NotStored++
                if(passive) passiveRateLimited++
                if(point.accuracyM<=config.v7MaxUncertaintyM && candidate.ageMs in 0..config.freshSeconds*1000L &&
                    (v7PendingEnd?.first?.observedMs?:Long.MIN_VALUE)<candidate.observedMs) {
                    raw.put("v7AdmissionReason","session_end")
                    v7PendingEnd=candidate to raw.toString()
                }
                if(candidate.directActive && (point.accuracyM>config.accuracyM || analysis.compatiblePrecise(candidate)))
                    policy.directFix(candidate.observedMs,candidate.receivedMs,point.provider,point.accuracyM)
                evaluate()
                return
            }
            if(v7PendingEnd?.first?.let { it.observedMs<=candidate.observedMs }==true) v7PendingEnd=null
            recent.add(key)
            if(v5) { recentIds[key]=id;receiptKinds[key]=mutableSetOf(passive) }
            if (recent.size > 512) { val first=recent.first();recent.remove(first);recentIds.remove(first);receiptKinds.remove(first) }
            capture.persistPosition(id, raw.toString())
            accepted++
            if(passive) passiveStored++
            maxGapMs = maxOf(maxGapMs, now - (lastAccepted ?: started))
            lastAccepted = now
            if(reason!=null) {
                retainedUnschedulable++
                diagnostic("raw_not_scheduling") { put("fixId",id);put("reason",reason) }
                return
            }
            if(v5 && policy.discoveryPosition(candidate)) diagnostic("discovery_hint") {
                put("fixId",id);put("reason","motion_and_position_shift");put("decisionState",decisionState(now))
            }
            attributeDirect(candidate,duplicate=false)
            if(config.algorithmVersion>=4 && analysis.compatiblePrecise(candidate) && policy.observeGps(candidate)) {
                diagnostic("passive_gps_recovery") {
                    put("fixId",id);put("providerHistory",providerHistory())
                }
            }
            if (independent) passiveOnly++
            if (point.accuracyM <= 25) within25++
            if (point.accuracyM <= 100) within100++
            if (!point.mock && point.accuracyM <= config.accuracyM && age in 0L..(if(config.algorithmVersion==1)10 else config.freshSeconds)*1_000_000_000L) {
                good++
                // Echoes around our own probe end remain raw but cannot extend freshness.
                if (config.algorithmVersion==1 && (active != SamplingPolicy.Request.PASSIVE || independent)) {
                    policy.goodFix(now, spatial.displacementExcess(point), point.speedMps, independent)
                }
            }
            if(config.algorithmVersion>=2) {
                // Hints only: a single observation never finalizes credibility or changes motion.
                if((candidate.probeId!=null || independent || config.algorithmVersion>=3) && analysis.provisionalSupport(candidate)) {
                    if(config.algorithmVersion>=3) {
                        policy.supportedFixV3(candidate.observedMs,false,candidate.directActive)
                        policy.qualityEvidence(candidate.observedMs,point.accuracyM,true)
                    }
                    else policy.supportedFix(now,candidate.probeId!=null,independent,false)
                    if(config.algorithmVersion<7) diagnostic("provisional_support") { put("fixId",id);put("probeId",candidate.probeId ?: JSONObject.NULL) }
                }
                analysis.offer(candidate).forEach { handleDecision(it,now) }
            }
        } catch (_: Exception) { fail("storage_failed"); return }
        evaluate()
    }

    private fun attributeDirect(candidate:TraceCandidate, duplicate:Boolean) {
        if(config.algorithmVersion<3 || config.mode!=ExperimentConfig.Mode.ADAPTIVE ||
            !candidate.directActive) return
        val point=candidate.point
        val usable=(analysis.compatiblePrecise(candidate) || (policy.v7!=null && point.accuracyM>config.accuracyM && !point.mock)) &&
            policy.directFix(candidate.observedMs,candidate.receivedMs,point.provider,point.accuracyM)
        diagnostic("direct_callback") {
            put("probeId",probes);put("request",active.name);put("provider",point.provider)
            put("observationElapsedMs",candidate.observedMs);put("accuracyM",point.accuracyM.toDouble())
            put("duplicateRaw",duplicate);put("usableForRequest",usable)
        }
    }

    private fun power(now:Long):PowerSnapshot {
        val previous=lastPower
        if(previous!=null && now-lastPowerCheck<5_000) return previous
        val (level,charging)=battery()
        val systemSave=getSystemService(PowerManager::class.java)?.isPowerSaveMode==true
        val threshold=level in 0..(if(config.algorithmVersion==1) 20 else config.lowBatteryPercent)
        val low=threshold || ((config.algorithmVersion==1 || config.respectPowerSave) && systemSave)
        val current=PowerSnapshot(level,charging,low,systemSave,threshold)
        if(if(config.algorithmVersion>=6) current!=previous else
            previous==null || previous.level!=level || previous.charging!=charging || previous.low!=low)
            diagnostic("power_state") {
                put("batteryPercent",level);put("charging",charging);put("lowPower",low)
                if(config.algorithmVersion>=6) {
                    put("systemPowerSave",systemSave);put("belowBatteryThreshold",threshold)
                    put("respectPowerSave",config.respectPowerSave);put("lowBatteryThresholdPercent",config.lowBatteryPercent)
                }
            }
        lastPower=current;lastPowerCheck=now
        return current
    }

    private fun diagnostic(type:String, fields:JSONObject.()->Unit={}) {
        if(!::sessionId.isInitialized) return
        val id=UUID.randomUUID().toString()
        val row=JSONObject().apply {
            put("schemaVersion",2);put("kind","event");put("event",type);put("id",id)
            put("sessionId",sessionId);put("epochMs",System.currentTimeMillis())
            put("elapsedMs",SystemClock.elapsedRealtime());fields()
        }
        capture.persistEvent(id,row.toString())
        diagnosticCount++
    }

    private fun recordSelection(selection:TraceSampler.Selected) {
        selected++
        diagnostic("sample_selected") {
            put("fixId",selection.candidate.id);put("reason",selection.reason)
        }
    }

    private fun handleDecision(d:TraceAnalysis.Decision, now:Long) {
        val p=d.candidate
        when {
            d.precise -> confirmedPrecise++
            d.credible -> confirmedCoarse++
            else -> uncertain++
        }
        val state=traceMotion.accept(d)
        diagnostic("fix_assessment") {
            put("fixId",p.id);put("quality",d.quality.name);put("reason",d.reason)
            put("fullWindow",d.fullWindow);put("segmentStart",d.segmentStart);put("motion",state.name)
            put("observationElapsedMs",p.observedMs);put("receivedElapsedMs",p.receivedMs)
        }
        if(d.precise) {
            // Attribute success only to the request which actually produced this callback.
            val sameProbe=active!=SamplingPolicy.Request.PASSIVE && p.probeId==probes
            if(config.algorithmVersion>=3) {
                policy.supportedFixV3(p.observedMs,true,p.directActive && sameProbe)
                policy.qualityEvidence(p.observedMs,p.point.accuracyM,true)
            }
            else if(p.independent || p.probeId!=null) {
                policy.supportedFix(p.receivedMs,sameProbe,p.independent && now-p.receivedMs<=
                    (config.confirmationSeconds+config.freshSeconds)*1000L,true)
            }
        }
        sampler.accept(d,state).forEach(::recordSelection)
    }

    private fun providerHistory() = JSONObject().apply {
        policy.history().forEach { (request,h) -> put(request.name,JSONObject().apply {
            put("attempts",h.attempts);put("successes",h.successes);put("consecutiveFailures",h.failures)
            put("retryAtElapsedMs",h.retryAt);put("lastSuccessElapsedMs",h.lastSuccess ?: JSONObject.NULL)
            put("accuracyM",h.accuracyM ?: JSONObject.NULL);put("latencyMs",h.latencyMs ?: JSONObject.NULL)
            if(config.algorithmVersion>=4) { put("backoffStreak",h.backoffStreak);put("passiveRecoveries",h.passiveRecoveries) }
        }) }
    }

    private fun decisionState(now:Long)=JSONObject().apply {
        put("spatialEvidence",policy.spatialEvidence());put("activityEvidence",policy.activityEvidence(now))
        put("effectiveMotion",policy.effectiveMotion(now).name)
        put("motionRecheckUntilElapsedMs",policy.recheckDeadline())
        put("nextMotionRecheckElapsedMs",policy.nextRecheckAt())
        if(config.algorithmVersion>=5) {
            put("suspectedMovement",policy.suspectedMovement(now));put("discoveryUntilElapsedMs",policy.discoveryDeadline())
            put("nextDiscoveryGpsElapsedMs",policy.nextDiscoveryAt())
        }
        if(config.algorithmVersion>=6) {
            put("nextStepGpsElapsedMs",policy.nextStepDiscoveryAt())
            lastPower?.let {
                put("batteryPercent",it.level);put("charging",it.charging);put("systemPowerSave",it.systemPowerSave)
                put("belowBatteryThreshold",it.belowThreshold);put("lowPower",it.low)
            }
        }
        policy.v7?.let { v ->
            val demand=v.evidence.demand(now)
            put("v7Demand",demand.reason);put("v7Needed",demand.needed);put("v7TargetAccuracyM",demand.accuracyM)
            put("v7UncertaintyM",demand.uncertaintyM.takeIf { it.isFinite() } ?: JSONObject.NULL)
            put("v7GlobalRetryElapsedMs",v.globalUntil);put("v7GpsRequestMsLastHour",v.gpsUsed(now))
            put("v7SpeedMps",v.evidence.speed(now))
        }
        put("energy",lastPower?.let { if(it.low) "low_power" else if(it.charging) "charging" else "normal" } ?: "unknown")
    }

    private fun publish(now: Long, level: Int, final: Boolean) {
        if (!::policy.isInitialized || !::sessionId.isInitialized) return
        val total = (now - started).coerceAtLeast(1)
        val requested = activeMs + currentActiveMs(now)
        val gap = maxOf(maxGapMs, now - (lastAccepted ?: started))
        diagnostics = "Active: ${config.label()} / V${config.algorithmVersion} / Mode: ${config.mode} / Motion: ${if(config.algorithmVersion>=4) policy.spatialEvidence() else policy.motion} / Request: $active\n" +
            (if(config.algorithmVersion>=4) "Evidence: ${policy.activityEvidence(now)} / Decision: ${policy.effectiveMotion(now)}\n" else "") +
            "Session: ${total / 1000}s / requested: ${requested / 1000}s (${requested * 100 / total}%)\n" +
            "Accepted: $accepted / good: $good / passive-only: $passiveOnly / rejected: $rejected\n" +
            "Accuracy <=25m: $within25 / <=100m: $within100 / max gap: ${gap / 1000}s\n" +
            "Battery: $startBattery% → $level% / charging seen: $everCharging\n" +
            "Providers: $available / motion sensor: ${::motion.isInitialized && motion.armed}\n" +
            "Probes: $probes / motion signals: $motionSignals / wake checks: $wakeChecks\n" +
            "Precise: $confirmedPrecise / coarse: $confirmedCoarse / uncertain: $uncertain / selected: $selected" +
            (if(config.algorithmVersion>=6) "\nPassive received: $passiveReceived / stored: $passiveStored / limited: $passiveRateLimited / step GPS suppressed: $stepGpsSuppressed" else "")
        if(config.algorithmVersion>=7) diagnostics += "\nV${config.algorithmVersion} skipped redundant observations: $v7NotStored"
        if (final || now - lastCheckpoint >= 30_000 || lastCheckpoint == 0L) {
            if(config.algorithmVersion>=6 && (final || lastPassiveSummary!=passiveReceived)) {
                diagnostic("passive_limit_summary") {
                    put("received",passiveReceived);put("stored",passiveStored);put("rateLimited",passiveRateLimited)
                }
                lastPassiveSummary=passiveReceived
            }
            val report = JSONObject().apply {
                put("kind", "session")
                put("sessionId", sessionId)
                put("config", config.json())
                put("configLabel",config.label())
                put("algorithmVersion",config.algorithmVersion)
                put("confirmedPrecise",confirmedPrecise)
                put("confirmedCoarse",confirmedCoarse)
                put("uncertain",uncertain)
                put("selected",selected)
                put("diagnosticEvents",diagnosticCount)
                if(config.algorithmVersion>=3) put("providerHistory",providerHistory())
                if(config.algorithmVersion>=4) put("decisionState",decisionState(now))
                put("androidSdk", Build.VERSION.SDK_INT)
                put("modernRequestsEffective", config.useModernRequests && Build.VERSION.SDK_INT >= 31)
                put("startEpochMs", startedEpoch)
                put("checkpointEpochMs", System.currentTimeMillis())
                put("completed", final)
                put("endState", state)
                put("elapsedMs", total)
                put("estimatedActiveRequestMs", requested)
                put("maxReceptionGapMs", gap)
                put("accepted", accepted)
                put("good", good)
                put("passiveOnlyCandidates", passiveOnly)
                put("rejected", rejected)
                put("within25m", within25)
                put("within100m", within100)
                put("probes", probes)
                put("motionSignals", motionSignals)
                if(config.algorithmVersion>=5) {
                    put("stepObservations",stepCount);put("stepSensorStatus",stepStatus)
                    put("gnssObservations",gnssCount);put("retainedUnschedulable",retainedUnschedulable)
                }
                if(config.algorithmVersion>=6) {
                    put("processPid",android.os.Process.myPid())
                    put("passiveCallbacksReceived",passiveReceived);put("passiveStored",passiveStored)
                    put("passiveRateLimited",passiveRateLimited);put("stepGpsSuppressed",stepGpsSuppressed)
                    lastPower?.let { put("systemPowerSave",it.systemPowerSave);put("belowBatteryThreshold",it.belowThreshold);put("lowPower",it.low) }
                }
                put("wakeChecks", wakeChecks)
                if(config.algorithmVersion>=7) put("v7NotStored",v7NotStored)
                put("batteryStartPercent", startBattery)
                put("batteryEndPercent", level)
                put("chargingSeen", everCharging)
                put("summary", diagnostics)
            }
            SessionReports.write(this, sessionId, report.toString())
            lastCheckpoint = now
        }
    }

    private fun fail(reason: String) {
        collecting = false
        state = reason
        stopSelf()
    }

    private fun notification(): Notification {
        val nm = requireNotNull(getSystemService(NotificationManager::class.java))
        nm.createNotificationChannel(NotificationChannel("footprint", "Footprint recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, FootprintService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "footprint")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("ALOHA Assistant · 足迹")
            .setContentText("正在本机记录位置 / Recording location locally")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "停止 / Stop", stop).build())
            .setOngoing(true).build()
    }

    override fun onDestroy() {
        collecting = false
        if (state == "collecting" || state == "stopping") state = "stopping"
        FootprintWakeReceiver.callback = null
        handler.removeCallbacks(ticker)
        handler.post {
            wakeIntent?.let { runCatching { getSystemService(AlarmManager::class.java)?.cancel(it); it.cancel() } }
            runCatching { contextSource?.close() }
            if (::position.isInitialized) runCatching { position.close() }
            if (::motion.isInitialized) runCatching { motion.close() }
            if (::stepSource.isInitialized) runCatching { stepSource.close() }
            val now=SystemClock.elapsedRealtime()
            val duration=currentActiveMs(now)
            activeMs += duration
            if (state == "stopping") state = "stopped"
            runCatching {
                if(::config.isInitialized) {
                    if(active!=SamplingPolicy.Request.PASSIVE) diagnostic("probe_end") {
                        put("probeId",probes);put("request",active.name);put("estimatedRequestMs",duration);put("reason","session_end")
                    }
                    active=SamplingPolicy.Request.PASSIVE
                    if(config.algorithmVersion>=2 && ::analysis.isInitialized) {
                        v7PendingEnd?.let { (p,json) ->
                            capture.persistPosition(p.id,json);accepted++;v7NotStored=(v7NotStored-1).coerceAtLeast(0)
                            if(!p.directActive) { passiveStored++;passiveRateLimited=(passiveRateLimited-1).coerceAtLeast(0) }
                            maxGapMs=maxOf(maxGapMs,p.receivedMs-(lastAccepted?:started));lastAccepted=p.receivedMs
                            if(p.point.accuracyM<=25) within25++
                            if(p.point.accuracyM<=100) within100++
                            if(p.point.accuracyM<=config.accuracyM) good++
                            if(p.independent) passiveOnly++
                            analysis.offer(p).forEach { handleDecision(it,now) }
                        }
                        v7PendingEnd=null
                        analysis.evaluate(now,force=true).forEach { handleDecision(it,now) }
                        sampler.finish()?.let(::recordSelection)
                    }
                    diagnostic("session_end") { put("state",state) }
                    publish(now,if(config.algorithmVersion>=6) power(now).level else battery().first,true)
                }
            }
                .onFailure { state = "final_checkpoint_failed" }
            try { store.close() } finally { sessionOpen = false }
        }
        worker.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val STOP = "org.aloha.assistant.STOP_FOOTPRINT"
        @Volatile var state: String = "stopped"
            private set
        @Volatile var diagnostics: String = "No session"
            private set
        @Volatile private var sessionOpen = false
        val busy: Boolean get() = sessionOpen
    }
}
