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

    private fun freshness(charging: Boolean, lowPower: Boolean): Long = 1000L * when {
        motion == Motion.STATIONARY -> if (charging) minOf(config.stationarySeconds, 120)
            else if (lowPower) maxOf(config.stationarySeconds, 300) else config.stationarySeconds
        charging -> config.chargingSeconds
        lowPower -> config.lowPowerSeconds
        motion == Motion.FAST -> config.fastSeconds
        else -> config.movingSeconds
    }

    fun motionSignal(now: Long) {
        movement(now)
        urgent = true
    }

    fun tick(now: Long, charging: Boolean, lowPower: Boolean, gps: Boolean, network: Boolean,
             fused: Boolean = false): Request {
        if (config.mode == ExperimentConfig.Mode.PASSIVE_ONLY) return Request.PASSIVE
        if (config.mode == ExperimentConfig.Mode.CONTINUOUS_GPS) {
            request = if (gps) Request.GPS else Request.PASSIVE
            return request
        }
        val available = setOfNotNull(
            Request.GPS.takeIf { gps }, Request.NETWORK.takeIf { network },
            Request.FUSED.takeIf { fused && config.preferFused })
        val fresh = lastGood?.let { now - it <= freshness(charging, lowPower) } ?: false
        if (request != Request.PASSIVE) {
            val limit = requireNotNull(durationMs(request))
            if (request !in available || now - since >= limit || (probeHadGoodFix && now - since >= 5_000)) {
                if (probeHadGoodFix) {
                    failures = 0
                    failedProviders.clear()
                    nextProbe = now + 5_000
                } else {
                    failures = minOf(4, failures + 1)
                    failedProviders.add(request)
                    nextProbe = now + (5_000L shl (failures - 1))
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
}
