package org.aloha.assistant.footprint

/** Pure, monotonic-time scheduler. It controls requests, never filters stored L0 fixes.
 * Timing values are experimental, not accuracy, coverage or battery guarantees.
 */
internal class SamplingPolicy(private val startedAt: Long) {
    enum class Request { PASSIVE, GPS, NETWORK }
    enum class Motion { UNKNOWN, MOVING, STATIONARY }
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
    private var failedProvider: Request? = null
    private var stableSince: Long? = null
    private var stableCount = 0

    fun movement(now: Long) {
        motion = Motion.MOVING
        stableSince = null
        stableCount = 0
        nextProbe = minOf(nextProbe, now)
    }

    /** displacement is from a retained anchor, not the immediately preceding jittery fix. */
    fun goodFix(now: Long, displacementM: Double?, speedMps: Double?, independentPassive: Boolean) {
        lastGood = now
        if ((displacementM != null && displacementM > 0) || (speedMps ?: 0.0) >= 1.5) {
            movement(now)
        } else if (displacementM != null) {
            if (stableSince == null) stableSince = now
            stableCount++
            if (stableCount >= 3 && now - (stableSince ?: now) >= 120_000) motion = Motion.STATIONARY
        }
        if (request != Request.PASSIVE) probeHadGoodFix = true
        // During or immediately after our own active request, passive callbacks
        // might be echoes of it. Only independent observations extend passive time.
        if (independentPassive && request == Request.PASSIVE && now - lastActiveEnd >= 5_000) {
            failures = 0
            failedProvider = null
            nextProbe = now
        }
    }

    private fun freshness(charging: Boolean, lowPower: Boolean): Long = when {
        motion == Motion.STATIONARY -> if (charging) 120_000 else if (lowPower) 300_000 else 180_000
        charging -> 8_000
        lowPower -> 45_000
        else -> 20_000
    }

    /** Motion events override stale stationary evidence, even if a fresh point exists. */
    private var urgent = false
    fun motionSignal(now: Long) {
        movement(now)
        urgent = true
    }

    fun tick(now: Long, charging: Boolean, lowPower: Boolean, gps: Boolean, network: Boolean): Request {
        val fresh = lastGood?.let { now - it <= freshness(charging, lowPower) } ?: false
        if (request != Request.PASSIVE) {
            val available = if (request == Request.GPS) gps else network
            val limit = if (request == Request.GPS) 30_000L else 20_000L
            if (!available || now - since >= limit || (probeHadGoodFix && now - since >= 5_000)) {
                if (probeHadGoodFix) {
                    failures = 0
                    failedProvider = null
                    nextProbe = now + 5_000
                } else {
                    failures = minOf(4, failures + 1)
                    failedProvider = request
                    nextProbe = now + (5_000L shl (failures - 1)).coerceAtMost(60_000L)
                }
                request = Request.PASSIVE
                lastActiveEnd = now
                since = now
            }
            return request
        }
        if ((!urgent && fresh) || now < nextProbe || now - lastActiveEnd < 5_000) return request
        val networkFirst = when (failedProvider) {
            Request.GPS -> true
            Request.NETWORK -> false
            else -> motion == Motion.STATIONARY
        }
        val candidate = when {
            networkFirst && network -> Request.NETWORK
            gps -> Request.GPS
            network -> Request.NETWORK
            else -> Request.PASSIVE
        }
        if (candidate != Request.PASSIVE) {
            request = candidate
            since = now
            probeHadGoodFix = false
            urgent = false
        }
        return request
    }
}
