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
        var accuracyM: Float? = null, var latencyMs: Long? = null,
        var backoffStreak: Int = 0, var passiveRecoveries: Int = 0
    )
    data class ProbeResult(val outcome: String, val provider: Request, val actualProvider: String?,
                           val accuracyM: Float?, val latencyMs: Long?)
    private val histories = Request.entries.filter { it != Request.PASSIVE }
        .associateWith { ProviderHistory(retryAt=startedAt) }
    val v7 = if(config.algorithmVersion>=7 && config.mode==ExperimentConfig.Mode.ADAPTIVE) V7Policy(startedAt,config) else null
    fun history() = (v7?.history ?: histories).mapValues { it.value.copy() }
    fun observeV7(p:TraceCandidate) { v7?.observe(p) }

    private val attempted = mutableSetOf<Request>()
    private var recheckUntil = startedAt
    private var nextMotionRecheckAt = startedAt
    private var recheckProbes = 0
    private var lastMotionHint: Long? = null
    private var priorGps: TraceCandidate? = null
    private var priorPassiveGps: TraceCandidate? = null
    private var fastUntil = startedAt
    private var lastHigh: Long? = null
    private var directHighObserved: Long? = null
    private var currentLimitMs: Long? = null
    private var currentMinRunMs = 5_000L
    private var verificationProbe = false
    private var hintUrgent = false
    private var fastUrgent = false
    private var discoveryUntil = startedAt
    private var nextDiscoveryGpsAt = startedAt
    private var discoveryReason = ""
    private var stepDiscoveryRetryAt = startedAt
    private var discoveryAnchor: TraceCandidate? = null
    private var shiftedCandidate: TraceCandidate? = null

    /** A bounded, provisional acquisition opportunity, not a user activity classification.
     * A new episode or corroborated changed low-power position may request one GPS
     * check. Repeated hints cannot extend it or reset provider backoff. */
    fun discoveryHint(now: Long, reason: String): Boolean {
        v7?.let { return it.hint(now) }
        if(config.algorithmVersion<5 || effectiveMotion(now) in setOf(Motion.MOVING,Motion.FAST) ||
            now<nextDiscoveryGpsAt) return false
        if(config.algorithmVersion>=6) {
            if(reason=="step_episode" && now<stepDiscoveryRetryAt) return false
            if(now<discoveryUntil && discoveryReason=="step_episode" && reason=="motion_and_position_shift") {
                discoveryReason=reason
                return true
            }
        }
        if(now<discoveryUntil) return false
        discoveryUntil=now+config.discoveryWindowSeconds*1000L
        discoveryReason=reason
        return true
    }
    fun discoveryPosition(p: TraceCandidate): Boolean {
        if(v7!=null) return false
        if(config.algorithmVersion<5 || p.point.mock || p.point.provider=="gps" ||
            p.ageMs !in 0..config.freshSeconds*1000L || p.point.accuracyM !in 1f..100f) return false
        if(effectiveMotion(p.receivedMs) in setOf(Motion.MOVING,Motion.FAST)) return false
        val old=discoveryAnchor
        if(old==null || old.point.coordinateSystem!=p.point.coordinateSystem) {
            discoveryAnchor=p;shiftedCandidate=null;return false
        }
        if(p.observedMs<=old.observedMs) return false
        val nearMotion=lastMotionHint?.let { p.receivedMs-it in 0..config.discoveryWindowSeconds*1000L }==true
        val threshold=maxOf(config.discoveryDisplacementM.toDouble(),(old.point.accuracyM+p.point.accuracyM)/2.0)
        if(!nearMotion || TraceGeometry.distance(old.point,p.point)<threshold) {
            shiftedCandidate=null;return false
        }
        val prior=shiftedCandidate
        if(prior!=null && p.observedMs-prior.observedMs in 1_000..config.discoveryWindowSeconds*1000L &&
            TraceGeometry.distance(prior.point,p.point)<=maxOf(25.0,(prior.point.accuracyM+p.point.accuracyM).toDouble())) {
            discoveryAnchor=p;shiftedCandidate=null
            return discoveryHint(p.receivedMs,"motion_and_position_shift")
        }
        if(prior==null || p.observedMs-prior.observedMs>=1_000) shiftedCandidate=p
        return false
    }
    fun discoveryDeadline()=discoveryUntil
    fun nextDiscoveryAt()=nextDiscoveryGpsAt
    fun nextStepDiscoveryAt()=stepDiscoveryRetryAt
    private fun updateStepPenalty(now:Long, effective:Motion, h:ProviderHistory) {
        if(config.algorithmVersion<6 || effective !in setOf(Motion.STATIONARY,Motion.UNKNOWN) ||
            h.backoffStreak<config.stepGpsFailureThreshold) return
        var seconds=config.discoveryGpsCooldownSeconds.toLong()
        repeat(h.backoffStreak-config.stepGpsFailureThreshold+1) {
            seconds=minOf(config.stepGpsMaxCooldownSeconds.toLong(),seconds*2)
        }
        stepDiscoveryRetryAt=maxOf(stepDiscoveryRetryAt,now+seconds*1000L)
    }
    fun suspectedMovement(now:Long)=config.algorithmVersion>=5 && now<discoveryUntil &&
        effectiveMotion(now) in setOf(Motion.UNKNOWN, Motion.STATIONARY)


    // These are evidence categories, not claims of human activity or an indoor environment.
    fun activityEvidence(now:Long) = if(lastMotionHint?.let { now-it<=config.motionEvidenceSeconds*1000L }==true)
        "recent_motion_hint" else "unknown"
    fun spatialEvidence() = if(motion==Motion.STATIONARY) "bounded_location" else motion.name.lowercase()
    fun effectiveMotion(now:Long) = v7?.evidence?.motion(now) ?: if(config.algorithmVersion>=4 && now<fastUntil) Motion.FAST else motion
    fun chargingBoost(now:Long,charging:Boolean,lowPower:Boolean) = charging && !lowPower && config.boostCharging &&
        effectiveMotion(now) in setOf(Motion.MOVING, Motion.FAST)
    fun recheckDeadline() = recheckUntil
    fun nextRecheckAt() = nextMotionRecheckAt

    /** Independent passive GPS evidence can remove an operational cooldown, not rewrite active history. */
    fun observeGps(p:TraceCandidate):Boolean {
        if(v7!=null) return false
        if(config.algorithmVersion<4 || p.point.provider!="gps" || p.point.mock ||
            p.point.accuracyM>config.highAccuracyM || p.ageMs !in 0..config.freshSeconds*1000L) return false
        fun pair(a:TraceCandidate?) = a!=null && p.observedMs-a.observedMs in 1_000..config.gpsConsistencyWindowSeconds*1000L &&
            a.point.coordinateSystem==p.point.coordinateSystem && TraceGeometry.feasible(a,p,config)
        val prior=priorGps
        if(pair(prior) && (prior?.point?.speedMps?:0.0)>=config.fastSpeedMps &&
            (p.point.speedMps?:0.0)>=config.fastSpeedMps) {
            val dt=(p.observedMs-prior!!.observedMs)/1000.0
            val distance=TraceGeometry.distance(prior.point,p.point)
            val upper=prior.point.accuracyM+p.point.accuracyM+
                (maxOf(prior.point.speedMps?:0.0,p.point.speedMps?:0.0)+config.slowConsistencySpeedMps)*dt
            if(distance>maxOf(5.0,dt*config.fastSpeedMps/2.0) && distance<=upper) {
                if(p.receivedMs>=fastUntil && motion!=Motion.FAST) fastUrgent=true
                fastUntil=p.receivedMs+config.fastEvidenceSeconds*1000L
            }
        }
        if(prior==null || p.observedMs>prior.observedMs) priorGps=p
        if(!p.independent) return false
        val passive=priorPassiveGps
        val recovery=pair(passive)
        if(passive==null || p.observedMs>passive.observedMs) priorPassiveGps=p
        if(!recovery) return false
        val h=histories.getValue(Request.GPS)
        val changed=h.retryAt>p.receivedMs || h.backoffStreak>0 || verifyAfter>p.receivedMs ||
            (config.algorithmVersion>=6 && stepDiscoveryRetryAt>p.receivedMs)
        if(config.algorithmVersion>=6) stepDiscoveryRetryAt=p.receivedMs
        if(changed) {
            h.retryAt=minOf(h.retryAt,p.receivedMs);h.backoffStreak=0;h.passiveRecoveries++
            verifyAfter=minOf(verifyAfter,p.receivedMs)
        }
        // Pair of independent high-quality passive fixes itself covers the high-precision target.
        // Start a new source-selection round: a recovered GPS should regain moving priority.
        if(request==Request.PASSIVE) attempted.clear()
        lastHigh=maxOf(lastHigh?:p.observedMs,p.observedMs)
        provisionalAt=maxOf(provisionalAt?:p.observedMs,p.observedMs)
        fastUrgent=false
        return changed
    }

    fun qualityEvidence(observedAt:Long, accuracyM:Float, supported:Boolean) {
        if(config.algorithmVersion>=4 && supported && accuracyM<=config.highAccuracyM)
            lastHigh=maxOf(lastHigh?:observedAt,observedAt)
    }

    private fun finishRecheck(now:Long) {
        recheckUntil=now
        nextMotionRecheckAt=maxOf(nextMotionRecheckAt,now+config.motionRecheckCooldownSeconds*1000L)
        hintUrgent=false
        hintCount=0
    }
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
    val failureCount get() = v7?.history?.values?.sumOf { it.failures } ?: if(config.algorithmVersion>=3) histories.values.sumOf { it.failures } else failures
    val nextProbeAt get() = v7?.nextProbe ?: nextProbe

    private var probeHadGoodFix = false
    private val failedProviders = mutableSetOf<Request>()
    private var stableSince: Long? = null
    private var stableCount = 0
    private var urgent = false

    fun durationMs(request: Request): Long? = if (config.mode == ExperimentConfig.Mode.CONTINUOUS_GPS) null
        else if(v7!=null && request==this.request) v7.limitMs
        else if(config.algorithmVersion>=4 && request==this.request && currentLimitMs!=null) currentLimitMs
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
        if(config.algorithmVersion>=4 && motion!=value && value in setOf(Motion.MOVING,Motion.FAST)) {
            recheckUntil=0;hintUrgent=false;hintCount=0
        }
        if(config.algorithmVersion>=5 && motion!=value) {
            if(value in setOf(Motion.MOVING,Motion.FAST)) { discoveryUntil=0;discoveryAnchor=null;shiftedCandidate=null }
            else if(motion in setOf(Motion.MOVING,Motion.FAST)) { discoveryAnchor=null;shiftedCandidate=null }
        }
        motion = value
    }

    /** Active listener observation, not subscription overlap. A duplicated passive
     * delivery must not hide the active-listener result. Result denotes usable
     * provider output, not a final trajectory assessment or physical GNSS use. */
    fun directFix(observedAt: Long, receivedAt: Long, provider: String, accuracyM: Float): Boolean {
        v7?.let { return it.directFix(observedAt,receivedAt,provider,accuracyM) }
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
        if(config.algorithmVersion>=4 && accuracyM<=config.highAccuracyM)
            directHighObserved=maxOf(directHighObserved?:observedAt,observedAt)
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
        v7?.let { lastMotionHint=now;it.hint(now);return }
        if(config.algorithmVersion>=4) {
            lastMotionHint=now
            if(effectiveMotion(now) in setOf(Motion.MOVING,Motion.FAST)) return
            if(now>=recheckUntil) {
                if(now<nextMotionRecheckAt) return
                recheckUntil=now+config.motionRecheckSeconds*1000L
                nextMotionRecheckAt=recheckUntil+config.motionRecheckCooldownSeconds*1000L
                hintUrgent=true;hintCount=0;lastAcceptedHint=null;lowPowerCheckedSinceHint=false;recheckProbes=0
            }
            if(lastAcceptedHint?.let { now-it>=config.motionGpsVerificationMinSpacingSeconds*1000L }!=false) {
                hintCount++;lastAcceptedHint=now
            }
            if(hintCount>=config.motionGpsVerificationSignals && now>=verifyAfter && lowPowerCheckedSinceHint) hintUrgent=true
            return
        }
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
        v7?.let {
            request=it.tick(now,charging,lowPower,available)
            motion=it.evidence.motion(now)
            lastResult=it.lastResult;selectionReason=it.reason
            return request
        }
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
        val v4=config.algorithmVersion>=4
        val effective=effectiveMotion(now)
        if(v4 && now>=recheckUntil) hintUrgent=false
        val boost=v4 && chargingBoost(now,charging,lowPower)
        val baseCadence=if(v4) 1000L * when {
            effective==Motion.STATIONARY -> if(lowPower) config.lowStationarySeconds else config.stationarySeconds
            lowPower -> config.lowPowerSeconds
            effective==Motion.FAST -> if(boost) minOf(config.chargingFastSeconds,config.fastSeconds) else config.fastSeconds
            boost -> minOf(config.chargingSeconds,config.movingSeconds)
            else -> config.movingSeconds
        } else freshness(charging,lowPower)
        val cadence=if(now<recheckUntil && motion in setOf(Motion.UNKNOWN,Motion.STATIONARY))
            (if(lowPower) config.lowPowerSeconds else minOf(config.movingSeconds,config.motionRecheckIntervalSeconds))*1000L
            else baseCadence
        val highNeeded=v4 && !lowPower && (effective==Motion.FAST || boost ||
            (config.algorithmVersion>=5 && config.preferHighAccuracyMoving && effective==Motion.MOVING))
        val highFresh=lastHigh?.let { now-it<=cadence }==true
        val normalFresh=latest?.let { now-it<=cadence }?:false
        val discoveryHighFresh=lastHigh?.let { now-it<=config.movingSeconds*1000L }==true
        if(config.algorithmVersion>=5 && discoveryHighFresh && now<discoveryUntil) discoveryUntil=now
        // Never bypass the GPS source's independent retry gate, or low battery.
        val earlyGps=config.algorithmVersion>=5 && !lowPower && now<discoveryUntil &&
            now>=nextDiscoveryGpsAt && effective in setOf(Motion.STATIONARY,Motion.UNKNOWN) &&
            (config.algorithmVersion<6 || discoveryReason!="step_episode" || now>=stepDiscoveryRetryAt) &&
            Request.GPS in available && now>=histories.getValue(Request.GPS).retryAt
        val fresh=if(highNeeded && Request.GPS in available && now>=histories.getValue(Request.GPS).retryAt)
            highFresh else normalFresh
        if(request!=Request.PASSIVE) {
            val expired=now-since>=requireNotNull(durationMs(request))
            val unavailable=request !in available
            val directSufficient=directObserved!=null && (!v4 || !highNeeded || request!=Request.GPS || directHighObserved!=null)
            val externalSufficient=externalSupport && (!highNeeded || highFresh)
            val satisfied=(directSufficient && now-since>=if(lowPower) 5_000L else currentMinRunMs) ||
                (externalSufficient && !directSufficient && now-since>=5_000)
            if(unavailable || expired || if(v4) satisfied else ((directObserved!=null || externalSupport) && now-since>=5_000)) {
                val h=histories.getValue(request)
                val outcome=when {
                    directObserved!=null -> {
                        h.successes++;h.failures=0;h.lastSuccess=now
                        val belowTarget=v4 && highNeeded && request==Request.GPS && directHighObserved==null
                        if(belowTarget) {
                            h.backoffStreak=minOf(30,h.backoffStreak+1)
                            var seconds=config.initialBackoffSeconds.toLong()
                            repeat(h.backoffStreak-1) { seconds=minOf(config.maxBackoffSeconds.toLong(),seconds*config.backoffMultiplier) }
                            if(effective==Motion.FAST) seconds=minOf(seconds,config.fastGpsBackoffSeconds.toLong())
                            h.retryAt=now+seconds*1000L
                        } else {
                            h.backoffStreak=0;h.retryAt=now
                            if(config.algorithmVersion>=6 && request==Request.GPS) stepDiscoveryRetryAt=now
                        }
                        if(v4 && directHighObserved!=null) lastHigh=maxOf(lastHigh?:directHighObserved!!,directHighObserved!!)
                        h.accuracyM=directAccuracy;h.latencyMs=directLatency
                        provisionalAt=maxOf(provisionalAt?:directObserved!!,directObserved!!)
                        attempted.clear()
                        if(belowTarget) "usable_below_high_target" else "usable_direct"
                    }
                    (if(v4) externalSufficient else externalSupport) -> {
                        // Other callbacks satisfied freshness, but did not establish source success/failure.
                        attempted.clear()
                        "satisfied_by_other_callback"
                    }
                    unavailable -> "unavailable"
                    else -> {
                        h.failures=minOf(30,h.failures+1)
                        h.backoffStreak=minOf(30,h.backoffStreak+1)
                        var seconds=config.initialBackoffSeconds.toLong()
                        repeat((if(v4) h.backoffStreak else h.failures)-1) {
                            seconds=minOf(config.maxBackoffSeconds.toLong(),seconds*config.backoffMultiplier)
                        }
                        if(v4 && request==Request.GPS && effective==Motion.FAST && !lowPower)
                            seconds=minOf(seconds,config.fastGpsBackoffSeconds.toLong())
                        h.retryAt=now+seconds*1000L
                        "no_usable_direct_fix"
                    }
                }
                if(request==Request.GPS && outcome in setOf("no_usable_direct_fix","usable_below_high_target"))
                    updateStepPenalty(now,effective,h)
                if(now<recheckUntil && request!=Request.GPS) lowPowerCheckedSinceHint=true
                if(v4 && (verificationProbe || (now<recheckUntil && recheckProbes>=config.motionRecheckMaxProbes))) {
                    finishRecheck(now)
                }
                lastResult=ProbeResult(outcome,request,directProvider,directAccuracy,directLatency)
                request=Request.PASSIVE;lastActiveEnd=now;since=now
                nextProbe=now+5_000
            }
            return request
        }
        // High-quality passive observations satisfy the demand even when a hint is pending.
        if(v4 && highFresh && normalFresh) {
            hintUrgent=false;fastUrgent=false;urgent=false
        }
        if(v4 && lowPower && normalFresh && recheckProbes>0) hintUrgent=false
        if((!urgent && !hintUrgent && !fastUrgent && !earlyGps && fresh) || now-lastActiveEnd<5_000 || now<nextProbe) return request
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
        val moving=effective==Motion.MOVING || effective==Motion.FAST
        val verification=!moving && !lowPower && now<recheckUntil && lowPowerCheckedSinceHint &&
            hintCount>=config.motionGpsVerificationSignals && now>=verifyAfter && Request.GPS in eligible
        val order=if(moving || verification || earlyGps) listOf(Request.GPS)+lowPowerOrder else lowPowerOrder+Request.GPS
        val candidate=if(verification || earlyGps) Request.GPS else order.firstOrNull { it in eligible && it !in attempted }
            ?: order.firstOrNull { it in eligible } ?: return request
        if(candidate in attempted) attempted.clear()
        attempted.add(candidate)
        histories.getValue(candidate).attempts++
        selectionReason=when {
            moving && candidate==Request.GPS -> "movement_gps"
            earlyGps && candidate==Request.GPS -> "suspected_motion_"+discoveryReason
            verification && candidate==Request.GPS -> "repeated_motion_hint_verification"
            candidate==Request.GPS -> "low_power_sources_unavailable_or_unusable"
            moving -> "gps_unavailable_or_backoff"
            urgent || hintUrgent -> "motion_hint_low_power_recheck"
            else -> "low_power_first"
        }
        if(config.algorithmVersion>=5 && earlyGps && candidate==Request.GPS) {
            nextDiscoveryGpsAt=now+config.discoveryGpsCooldownSeconds*1000L
            discoveryUntil=now
        }
        verificationProbe=v4 && candidate==Request.GPS && !moving && now<recheckUntil
        if(candidate==Request.GPS && !moving && now<recheckUntil) {
            hintCount=0;verifyAfter=now+(if(v4) config.boundedGpsVerificationCooldownSeconds else config.motionRecheckSeconds)*1000L
        }
        if(v4 && now<recheckUntil) recheckProbes++
        request=candidate;since=now;urgent=false;hintUrgent=false;fastUrgent=false
        currentLimitMs=if(v4 && candidate==Request.GPS && effective==Motion.FAST && !lowPower)
            config.fastGpsProbeSeconds*1000L else (if(candidate==Request.GPS) config.gpsProbeSeconds else config.networkProbeSeconds)*1000L
        currentMinRunMs=when {
            v4 && candidate==Request.GPS && effective==Motion.FAST && !lowPower -> config.fastGpsMinRunSeconds*1000L
            config.algorithmVersion>=5 && candidate==Request.GPS && !lowPower && (moving || earlyGps) ->
                minOf(config.movingGpsMinRunSeconds*1000L,requireNotNull(currentLimitMs))
            else -> 5_000L
        }
        directAccuracy=null;directProvider=null;directLatency=null;directObserved=null;directHighObserved=null;externalSupport=false
        return request
    }

}
