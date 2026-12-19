package org.aloha.assistant.footprint

/** Monotonic, provider-neutral request policy; never filters stored L0. */
internal class SamplingPolicy(startedAt: Long, private val config: ExperimentConfig = ExperimentConfig()) {
    enum class Request { PASSIVE, GPS, NETWORK, FUSED }
    enum class Motion { UNKNOWN, MOVING, FAST, STATIONARY }
    var request = Request.PASSIVE
        private set
    var motion = Motion.UNKNOWN
        private set
    var lastGood: Long? = null
        private set
    private var since = startedAt
    private var nextProbe = startedAt
    private var lastActiveEnd = startedAt - 5_000
    private var failures = 0
    private var provisionalAt: Long? = null
    data class ProviderHistory(
        var attempts: Int = 0, var successes: Int = 0, var failures: Int = 0,
        var retryAt: Long = 0, var lastSuccess: Long? = null,
        var accuracyM: Float? = null, var latencyMs: Long? = null
    )
    data class ProbeResult(val outcome: String, val provider: Request, val actualProvider: String?,
                           val accuracyM: Float?, val latencyMs: Long?)
    private val histories = Request.entries.filter { it != Request.PASSIVE }
        .associateWith { ProviderHistory(retryAt=startedAt) }
    fun history() = histories.mapValues { it.value.copy() }
    private val attempted = mutableSetOf<Request>()
    private var recheckUntil = startedAt
    private var lastAcceptedHint: Long? = null
    private var hintCount = 0
    private var verifyAfter = startedAt
    private var lowPowerCheckedSinceHint = false
    private var directAccuracy: Float? = null
    private var directProvider: String? = null
    private var directLatency: Long? = null
    private var directObserved: Long? = null
    private var externalSupport = false
    var lastResult: ProbeResult? = null
        private set
    var selectionReason = ""
        private set
    val failureCount get() = if(config.algorithmVersion>=3) histories.values.sumOf { it.failures } else failures
    val nextProbeAt get() = nextProbe

    private var probeHadGoodFix = false
    private val failedProviders = mutableSetOf<Request>()
    private var stableSince: Long? = null
    private var stableCount = 0
    private var urgent = false

    fun durationMs(request: Request): Long? = if (config.mode == ExperimentConfig.Mode.CONTINUOUS_GPS) null
        else (if (request == Request.GPS) config.gpsProbeSeconds else config.networkProbeSeconds) * 1000L

    private fun movement(now: Long, fast: Boolean = false) {
        motion = if (fast) Motion.FAST else Motion.MOVING
        stableSince = null
        stableCount = 0
        nextProbe = minOf(nextProbe, now)
    }

    /** displacement is excess beyond both the anchor radius and reported uncertainty. */
    fun goodFix(now: Long, displacementM: Double?, speedMps: Double?, independentPassive: Boolean) {
        val previousGood = lastGood
        lastGood = now
        if ((displacementM != null && displacementM > 0) || (speedMps ?: 0.0) >= 1.5) {
            movement(now, (speedMps ?: 0.0) >= config.fastSpeedMps)
        } else if (displacementM != null) {
            // Sparse observations must not be mistaken for continuous stationary evidence.
            if (previousGood == null || now - previousGood > maxOf(config.stableSeconds * 1000L, 60_000L)) {
                stableSince = null
                stableCount = 0
                if (motion == Motion.STATIONARY) motion = Motion.UNKNOWN
            }
            if (stableSince == null) stableSince = now
            stableCount++
            if (stableCount >= 3 && now - (stableSince ?: now) >= config.stableSeconds * 1000L) motion = Motion.STATIONARY
        }
        if (request != Request.PASSIVE) probeHadGoodFix = true
        if (independentPassive && request == Request.PASSIVE && now - lastActiveEnd >= 5_000) {
            failures = 0
            failedProviders.clear()
            nextProbe = now
        }
    }

    /** V2: delayed confirmed motion evidence is separate from provisional probe freshness. */
    fun setMotion(value: Motion) {
        if(config.algorithmVersion>=3 && motion in setOf(Motion.UNKNOWN,Motion.STATIONARY) &&
            value in setOf(Motion.MOVING,Motion.FAST)) {
            urgent = true
            attempted.clear()
        }
        motion = value
    }

    /** Active listener observation, not subscription overlap. A duplicated passive
     * delivery must not hide the active-listener result. Result denotes usable
     * provider output, not a final trajectory assessment or physical GNSS use. */
    fun directFix(observedAt: Long, receivedAt: Long, provider: String, accuracyM: Float): Boolean {
        if(config.algorithmVersion<3 || request==Request.PASSIVE || observedAt<since ||
            receivedAt<since || !accuracyM.isFinite() || accuracyM<=0 || accuracyM>config.accuracyM) return false
        // Native fused may report a constituent location provider; the listener is authoritative
        // for the request identity. A GPS/network listener must match its provider.
        if(request!=Request.FUSED && !provider.equals(request.name,ignoreCase=true)) return false
        if(directAccuracy==null || accuracyM<directAccuracy!!) {
            directAccuracy=accuracyM;directProvider=provider
        }
        if(directLatency==null) directLatency=receivedAt-since
        directObserved=maxOf(directObserved?:observedAt,observedAt)
        return true
    }

    /** Global usable evidence and independent source statistics are separate. */
    fun supportedFixV3(observedAt: Long, confirmed: Boolean, direct: Boolean) {
        if(confirmed) lastGood=maxOf(lastGood?:observedAt,observedAt)
        else provisionalAt=maxOf(provisionalAt?:observedAt,observedAt)
        if(request!=Request.PASSIVE && observedAt>=since && !direct) externalSupport=true
        if(request==Request.PASSIVE) attempted.clear()
    }
    fun supportedFix(receivedAt: Long, currentProbe: Boolean, independent: Boolean, confirmed: Boolean) {
        if (confirmed) lastGood = maxOf(lastGood ?: receivedAt, receivedAt)
        else provisionalAt = maxOf(provisionalAt ?: receivedAt, receivedAt)
        if (currentProbe && request != Request.PASSIVE) probeHadGoodFix = true
        if (independent && request == Request.PASSIVE) {
            failures = 0
            failedProviders.clear()
            nextProbe = minOf(nextProbe,receivedAt)
        }
    }
    private fun freshness(charging: Boolean, lowPower: Boolean): Long = 1000L * if(config.algorithmVersion>=2) when {
        motion==Motion.STATIONARY -> if(lowPower) config.lowStationarySeconds
            else if(charging && config.boostCharging) config.chargingStationarySeconds else config.stationarySeconds
        lowPower -> config.lowPowerSeconds
        charging && config.boostCharging -> config.chargingSeconds
        motion==Motion.FAST -> config.fastSeconds
        else -> config.movingSeconds
    } else when {
        motion == Motion.STATIONARY -> if (charging) minOf(config.stationarySeconds, 120)
            else if (lowPower) maxOf(config.stationarySeconds, 300) else config.stationarySeconds
        charging -> config.chargingSeconds
        lowPower -> config.lowPowerSeconds
        motion == Motion.FAST -> config.fastSeconds
        else -> config.movingSeconds
    }

    fun motionSignal(now: Long) {
        if(config.algorithmVersion==1) {
            movement(now)
            urgent = true
        } else if(config.algorithmVersion>=3) {
            if(motion==Motion.STATIONARY || motion==Motion.UNKNOWN) {
                // A cue alone cannot prove movement; temporarily check at moving cadence.
                if(now>=recheckUntil) {
                    urgent=true;hintCount=0;lastAcceptedHint=null;lowPowerCheckedSinceHint=false
                }
                if(lastAcceptedHint?.let { now-it>=config.motionGpsVerificationMinSpacingSeconds*1000L }!=false) {
                    hintCount++;lastAcceptedHint=now
                }
                recheckUntil=now+config.motionRecheckSeconds*1000L
                if(hintCount>=config.motionGpsVerificationSignals && now>=verifyAfter && lowPowerCheckedSinceHint) urgent=true
            }
        } else if(motion==Motion.STATIONARY) {
            motion=Motion.UNKNOWN
            urgent=true
        }
    }

    fun tick(now: Long, charging: Boolean, lowPower: Boolean, gps: Boolean, network: Boolean,
             fused: Boolean = false): Request {
        if (config.mode == ExperimentConfig.Mode.PASSIVE_ONLY) return Request.PASSIVE
        if (config.mode == ExperimentConfig.Mode.CONTINUOUS_GPS) {
            request = if (gps) Request.GPS else Request.PASSIVE
            return request
        }
        val available = setOfNotNull(
            Request.GPS.takeIf { gps && config.useGps }, Request.NETWORK.takeIf { network && config.useNetwork },
            Request.FUSED.takeIf { fused && config.preferFused })
        if(config.algorithmVersion>=3) return tickV3(now,charging,lowPower,available)
        val latest = if(config.algorithmVersion==2) listOfNotNull(lastGood,provisionalAt).maxOrNull() else lastGood
        val fresh = latest?.let { now - it <= freshness(charging, lowPower) } ?: false
        if (request != Request.PASSIVE) {
            val limit = requireNotNull(durationMs(request))
            if (request !in available || now - since >= limit || (probeHadGoodFix && now - since >= 5_000)) {
                if (probeHadGoodFix) {
                    failures = 0
                    failedProviders.clear()
                    nextProbe = now + 5_000
                } else {
                    failures = minOf(if(config.algorithmVersion==2) 30 else 4, failures + 1)
                    failedProviders.add(request)
                    nextProbe = now + if(config.algorithmVersion==1) (5_000L shl (failures - 1))
                    else {
                        var seconds=config.initialBackoffSeconds.toLong()
                        repeat(failures-1) { seconds=minOf(config.maxBackoffSeconds.toLong(),seconds*config.backoffMultiplier) }
                        seconds*1000L
                    }
                }
                request = Request.PASSIVE
                lastActiveEnd = now
                since = now
            }
            return request
        }
        if ((!urgent && fresh) || now < nextProbe || now - lastActiveEnd < 5_000) return request
        val order = if (motion == Motion.STATIONARY)
            listOf(Request.FUSED, Request.NETWORK, Request.GPS)
        else listOf(Request.GPS, Request.FUSED, Request.NETWORK)
        val eligible = order.filter { it in available }
        if (eligible.isNotEmpty() && eligible.all { it in failedProviders }) failedProviders.clear()
        val candidate = eligible.firstOrNull { it !in failedProviders } ?: Request.PASSIVE
        if (candidate != Request.PASSIVE) {
            request = candidate
            since = now
            probeHadGoodFix = false
            urgent = false
        }
        return request
    }

    private fun tickV3(now:Long, charging:Boolean, lowPower:Boolean, available:Set<Request>):Request {
        val latest=listOfNotNull(lastGood,provisionalAt).maxOrNull()
        val cadence=if(now<recheckUntil && motion in setOf(Motion.UNKNOWN,Motion.STATIONARY))
            (if(lowPower) config.lowPowerSeconds else minOf(config.movingSeconds,config.motionRecheckIntervalSeconds))*1000L
            else freshness(charging,lowPower)
        val fresh=latest?.let { now-it<=cadence }?:false
        if(request!=Request.PASSIVE) {
            val expired=now-since>=requireNotNull(durationMs(request))
            val unavailable=request !in available
            if(unavailable || expired || ((directObserved!=null || externalSupport) && now-since>=5_000)) {
                val h=histories.getValue(request)
                val outcome=when {
                    directObserved!=null -> {
                        h.successes++;h.failures=0;h.retryAt=now;h.lastSuccess=now
                        h.accuracyM=directAccuracy;h.latencyMs=directLatency
                        provisionalAt=maxOf(provisionalAt?:directObserved!!,directObserved!!)
                        attempted.clear()
                        "usable_direct"
                    }
                    externalSupport -> {
                        // Other callbacks satisfied freshness, but did not establish source success/failure.
                        attempted.clear()
                        "satisfied_by_other_callback"
                    }
                    unavailable -> "unavailable"
                    else -> {
                        h.failures=minOf(30,h.failures+1)
                        var seconds=config.initialBackoffSeconds.toLong()
                        repeat(h.failures-1) {
                            seconds=minOf(config.maxBackoffSeconds.toLong(),seconds*config.backoffMultiplier)
                        }
                        h.retryAt=now+seconds*1000L
                        "no_usable_direct_fix"
                    }
                }
                if(now<recheckUntil && request!=Request.GPS) lowPowerCheckedSinceHint=true
                lastResult=ProbeResult(outcome,request,directProvider,directAccuracy,directLatency)
                request=Request.PASSIVE;lastActiveEnd=now;since=now
                nextProbe=now+5_000
            }
            return request
        }
        if((!urgent && fresh) || now-lastActiveEnd<5_000 || now<nextProbe) return request
        // Independent cooldowns survive success, passive evidence and motion hints from other sources.
        val eligible=available.filter { now>=histories.getValue(it).retryAt }
        if(eligible.isEmpty()) {
            // No global failure cooldown: re-check provider availability each tick.
            return request
        }
        val lowPowerOrder=listOf(Request.FUSED,Request.NETWORK).sortedWith(
            compareByDescending<Request> {
                histories.getValue(it).lastSuccess?.let { t -> now-t<=config.providerHistorySeconds*1000L }==true
            }.thenBy {
                val h=histories.getValue(it)
                if(h.lastSuccess?.let { t -> now-t<=config.providerHistorySeconds*1000L }==true)
                    h.accuracyM?:Float.MAX_VALUE else Float.MAX_VALUE
            }.thenBy {
                val h=histories.getValue(it)
                if(h.lastSuccess?.let { t -> now-t<=config.providerHistorySeconds*1000L }==true)
                    h.latencyMs?:Long.MAX_VALUE else Long.MAX_VALUE
            }
        )
        val moving=motion==Motion.MOVING || motion==Motion.FAST
        val verification=!moving && !lowPower && now<recheckUntil && lowPowerCheckedSinceHint &&
            hintCount>=config.motionGpsVerificationSignals && now>=verifyAfter && Request.GPS in eligible
        val order=if(moving || verification) listOf(Request.GPS)+lowPowerOrder else lowPowerOrder+Request.GPS
        val candidate=if(verification) Request.GPS else order.firstOrNull { it in eligible && it !in attempted }
            ?: order.firstOrNull { it in eligible } ?: return request
        if(candidate in attempted) attempted.clear()
        attempted.add(candidate)
        histories.getValue(candidate).attempts++
        selectionReason=when {
            moving && candidate==Request.GPS -> "movement_gps"
            verification && candidate==Request.GPS -> "repeated_motion_hint_verification"
            candidate==Request.GPS -> "low_power_sources_unavailable_or_unusable"
            moving -> "gps_unavailable_or_backoff"
            urgent -> "motion_hint_low_power_recheck"
            else -> "low_power_first"
        }
        if(candidate==Request.GPS && !moving && now<recheckUntil) {
            hintCount=0;verifyAfter=now+config.motionRecheckSeconds*1000L
        }
        request=candidate;since=now;urgent=false
        directAccuracy=null;directProvider=null;directLatency=null;directObserved=null;externalSupport=false
        return request
    }

}
