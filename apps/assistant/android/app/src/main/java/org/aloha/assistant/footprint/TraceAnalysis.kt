package org.aloha.assistant.footprint

import kotlin.math.*

/** Pure, bounded, provider-neutral analysis. L0 is persisted before admission here. */
internal data class TraceCandidate(
    val id: String, val point: Observation, val receivedMs: Long,
    val ageMs: Long, val independent: Boolean, val probeId: Long?,
    val charging: Boolean = false, val lowPower: Boolean = false,
    val directActive: Boolean = false
) {
    val observedMs get() = point.elapsedNanos / 1_000_000L
}

internal object TraceGeometry {
    fun distance(a: Observation, b: Observation): Double {
        val x = Math.toRadians(a.latitude)
        val y = Math.toRadians(b.latitude)
        val h = sin((y-x)/2).pow(2) + cos(x)*cos(y)*sin(Math.toRadians(b.longitude-a.longitude)/2).pow(2)
        return 12_742_000 * asin(sqrt(h.coerceIn(0.0,1.0)))
    }
    fun feasible(a: TraceCandidate, b: TraceCandidate, c: ExperimentConfig): Boolean {
        if (b.observedMs < a.observedMs) return false
        val dt = (b.observedMs-a.observedMs)/1000.0
        if (dt > c.gapSeconds) return true
        if (a.point.coordinateSystem != b.point.coordinateSystem) return false
        return distance(a.point,b.point) <= a.point.accuracyM+b.point.accuracyM+
            c.maxLandSpeedMps*max(0.1,dt)
    }
    /** Local tangent-plane distance to segment. Longitude delta wraps at the dateline. */
    fun deviation(a: Observation, b: Observation, p: Observation): Double {
        fun xy(q: Observation): Pair<Double,Double> {
            val lon = (q.longitude-p.longitude+540)%360-180
            return lon*111195*cos(Math.toRadians(p.latitude)) to (q.latitude-p.latitude)*111195
        }
        val (x,y)=xy(a); val (u,v)=xy(b)
        val dx=u-x; val dy=v-y; val d=dx*dx+dy*dy
        val t=if(d==0.0) 0.0 else (-(x*dx+y*dy)/d).coerceIn(0.0,1.0)
        return hypot(x+dx*t,y+dy*t)
    }
    fun turn(a: Observation,b: Observation,c: Observation): Double {
        fun bearing(p: Observation,q: Observation): Double {
            val x=Math.toRadians(p.latitude); val y=Math.toRadians(q.latitude)
            val d=Math.toRadians(q.longitude-p.longitude)
            return Math.toDegrees(atan2(sin(d)*cos(y),cos(x)*sin(y)-sin(x)*cos(y)*cos(d)))
        }
        return abs((bearing(b,c)-bearing(a,b)+540)%360-180)
    }
}

internal class TraceAnalysis(private val c: ExperimentConfig) {
    enum class Quality { HIGH, PRECISE, COARSE, CONFLICT, INELIGIBLE, LATE }
    data class Decision(val candidate: TraceCandidate, val quality: Quality,
                        val segmentStart: Boolean, val fullWindow: Boolean, val reason: String) {
        val credible get() = quality in setOf(Quality.HIGH,Quality.PRECISE,Quality.COARSE)
        val precise get() = quality == Quality.HIGH || quality == Quality.PRECISE
    }
    private val pending=mutableListOf<TraceCandidate>()
    private var anchor: TraceCandidate?=null
    private var provisional: TraceCandidate?=null
    private var lastEvaluation=Long.MIN_VALUE
    private val gpsReferences=ArrayDeque<TraceCandidate>()

    /** Do not infer a false return to a stale network coordinate. Two mutually
     * compatible high-quality, slow GPS observations must bracket and contradict
     * the candidate (a very recent prior pair may temporarily veto scheduling)
     * even after accounting for reported uncertainty and time.
     * This is bounded, conservative derived evidence; not an L0 admission rule. */
    private fun referenceGps(p:TraceCandidate)=eligible(p) && p.point.provider=="gps" &&
        p.point.accuracyM<=c.highAccuracyM && p.point.speedMps?.let { it in 0.0..c.slowConsistencySpeedMps.toDouble() }==true
    private fun crossSourceConflict(p:TraceCandidate, refs:List<TraceCandidate>, scheduling:Boolean=false):Boolean {
        if(c.algorithmVersion<4 || p.point.provider=="gps") return false
        val local=refs.filter {
            referenceGps(it) && it.point.coordinateSystem==p.point.coordinateSystem &&
                abs(it.observedMs-p.observedMs)<=c.gpsConsistencyWindowSeconds*1000L
        }.sortedBy { it.observedMs }
        // Near-time pairs must themselves be compatible with the conservative slow-motion bound.
        fun reachable(a:TraceCandidate,b:TraceCandidate):Boolean =
            TraceGeometry.distance(a.point,b.point)<=a.point.accuracyM+b.point.accuracyM+
                c.slowConsistencySpeedMps*abs(a.observedMs-b.observedMs)/1000.0
        return local.zipWithNext().any { (a,b) ->
            b.observedMs-a.observedMs in 1_000..c.gpsConsistencyWindowSeconds*1000L &&
                (p.observedMs in a.observedMs..b.observedMs ||
                    (scheduling && p.observedMs-b.observedMs in 0..5_000L)) &&
                reachable(a,b) && !reachable(a,p) && !reachable(b,p)
        }
    }
    private fun knownGps()=(gpsReferences.toList()+pending.filter(::referenceGps)).distinctBy { it.id }
    private fun eligible(p: TraceCandidate)=!p.point.mock && p.ageMs in 0..c.freshSeconds*1000L &&
        p.point.accuracyM<=c.coarseAccuracyM

    /** Two consistent, fresh, precise observations may provisionally satisfy a probe.
     * This is only a scheduling hint, not a finalized credibility decision. */
    fun compatiblePrecise(p: TraceCandidate): Boolean =
        eligible(p) && p.point.accuracyM <= c.accuracyM &&
            (anchor?.let { TraceGeometry.feasible(it,p,c) } != false) &&
            (c.algorithmVersion<4 || !crossSourceConflict(p,knownGps(),scheduling=true))

    fun provisionalSupport(p: TraceCandidate): Boolean {
        if (!eligible(p) || p.point.accuracyM>c.accuracyM) return false
        if(c.algorithmVersion>=4 && crossSourceConflict(p,knownGps(),scheduling=true)) return false
        val prior=provisional
        val confirmed=anchor
        if (confirmed!=null && !TraceGeometry.feasible(confirmed,p,c)) return false
        if (prior!=null && p.observedMs<=prior.observedMs) return false
        provisional=p
        return prior!=null && p.observedMs-prior.observedMs in 500..c.freshSeconds*1000L &&
            TraceGeometry.feasible(prior,p,c)
    }

    fun offer(p: TraceCandidate): List<Decision> {
        if (!eligible(p)) return listOf(Decision(p,Quality.INELIGIBLE,false,true,
            if(p.point.mock) "mock" else if(p.ageMs !in 0..c.freshSeconds*1000L) "age" else "accuracy"))
        if (anchor?.let { p.observedMs<it.observedMs }==true)
            return listOf(Decision(p,Quality.LATE,false,true,"out_of_order"))
        pending.add(p)
        // Hard cap on computation and memory; early finalizations explicitly marked.
        return if (pending.size>=256) evaluate(p.receivedMs,force=false,pressure=true) else emptyList()
    }
    fun evaluate(now: Long, force: Boolean=false, pressure: Boolean=false): List<Decision> {
        if (pending.isEmpty()) return emptyList()
        if (!force && !pressure && lastEvaluation!=Long.MIN_VALUE && now-lastEvaluation<5_000) return emptyList()
        val sorted=pending.sortedBy { it.observedMs }
        val ready=sorted.filter { force || now-it.receivedMs>=c.confirmationSeconds*1000L }.toMutableList()
        if (pressure && ready.isEmpty()) ready.add(sorted.first())
        if (ready.isEmpty()) return emptyList()
        lastEvaluation=now
        // Max-weight feasible subsequence of a bounded window, anchored to previous confirmed evidence.
        val scores=DoubleArray(sorted.size){-1.0}; val prev=IntArray(sorted.size){-1}
        val old=anchor
        val conflicting=if(c.algorithmVersion>=4) {
            val refs=knownGps()
            sorted.filter { crossSourceConflict(it,refs) }.map { it.id }.toSet()
        } else emptySet()
        for (j in sorted.indices) {
            val p=sorted[j]
            if(p.id in conflicting) continue
            val weight=when {
                p.point.accuracyM<=c.accuracyM && p.point.provider=="gps" -> 3.0
                p.point.accuracyM<=c.accuracyM -> 2.0
                p.point.accuracyM<=100 -> 1.0
                else -> 0.6
            }
            if (old==null || TraceGeometry.feasible(old,p,c)) scores[j]=weight
            for(i in 0 until j) if(scores[i]>=0 && scores[i]+weight>scores[j] &&
                TraceGeometry.feasible(sorted[i],p,c)) {
                scores[j]=scores[i]+weight;prev[j]=i
            }
        }
        var j=scores.indices.maxByOrNull { scores[it] } ?: -1
        val chosen=mutableSetOf<String>()
        if(j>=0 && scores[j]>=0) while(j>=0) { chosen.add(sorted[j].id); j=prev[j] }
        val result=ready.map { p ->
            val previous=anchor
            val full=now-p.receivedMs>=c.confirmationSeconds*1000L
            if(p.id !in chosen || (previous!=null && p.observedMs<previous.observedMs)) {
                Decision(p,Quality.CONFLICT,false,full,if(p.id in conflicting) "cross_source_slow_gps_conflict" else "inconsistent_path")
            } else {
                val gap=previous==null || p.observedMs-previous.observedMs>c.gapSeconds*1000L ||
                    previous.point.coordinateSystem!=p.point.coordinateSystem
                anchor=p
                if(c.algorithmVersion>=4 && referenceGps(p)) {
                    gpsReferences.addLast(p)
                    while(gpsReferences.size>32 || p.observedMs-gpsReferences.first().observedMs>c.gpsConsistencyWindowSeconds*2000L)
                        gpsReferences.removeFirst()
                }
                val quality=when {
                    p.point.accuracyM<=c.highAccuracyM -> Quality.HIGH
                    p.point.accuracyM<=c.accuracyM -> Quality.PRECISE
                    else -> Quality.COARSE
                }
                Decision(p,quality,gap,full,"consistent_path")
            }
        }
        val ids=ready.map { it.id }.toSet()
        pending.removeAll { it.id in ids }
        return result
    }
}

internal class TraceMotion(private val c: ExperimentConfig) {
    var state=SamplingPolicy.Motion.UNKNOWN
        private set
    private var anchor: TraceCandidate?=null
    private var movementFirst: TraceCandidate?=null
    private var movementCount=0
    private var stableSince=0L
    private var stableCount=0
    private var lastPrecise: Long?=null
    private var lastObservation: Long?=null
    private var lastFast: TraceCandidate?=null

    fun hint() {
        if(c.algorithmVersion >= 3) return // A sensor hint requests a recheck; it is not displacement evidence.
        if(state==SamplingPolicy.Motion.STATIONARY) state=SamplingPolicy.Motion.UNKNOWN
        stableCount=0
    }
    private fun evidenceWindowMs() = (if(c.algorithmVersion>=3) c.motionEvidenceSeconds else c.gapSeconds)*1000L
    fun expire(now: Long) {
        val evidenceMs = evidenceWindowMs()
        if(c.algorithmVersion>=4 && state==SamplingPolicy.Motion.FAST &&
            lastFast?.let { now-it.observedMs>c.fastEvidenceSeconds*1000L }!=false)
            state=SamplingPolicy.Motion.MOVING
        if(lastObservation?.let { now-it>evidenceMs }==true) {
            state=SamplingPolicy.Motion.UNKNOWN
            anchor=null;movementFirst=null;movementCount=0;stableCount=0
        }
        if(lastPrecise?.let { now-it>evidenceMs }!=false) {
            stableCount=0
            if(state==SamplingPolicy.Motion.STATIONARY) state=SamplingPolicy.Motion.UNKNOWN
        }
    }
    fun accept(d: TraceAnalysis.Decision): SamplingPolicy.Motion {
        if(!d.credible) return state
        val p=d.candidate; val t=p.observedMs
        expire(t)
        if(d.precise) lastPrecise=t
        lastObservation=t
        val a=anchor
        if(a==null || (d.segmentStart && c.algorithmVersion<3) ||
            a.point.coordinateSystem!=p.point.coordinateSystem) {
            anchor=p;state=SamplingPolicy.Motion.UNKNOWN;movementFirst=null;movementCount=0
            stableSince=t;stableCount=if(d.precise)1 else 0
            if(c.algorithmVersion>=4 && d.precise && p.point.provider=="gps" && p.point.accuracyM<=c.highAccuracyM &&
                (p.point.speedMps?:0.0)>=c.fastSpeedMps) lastFast=p
            return state
        }
        val outside=TraceGeometry.distance(a.point,p.point)>max(c.anchorRadiusM.toDouble(),(a.point.accuracyM+p.point.accuracyM).toDouble())
        val speed=p.point.speedMps ?: 0.0
        val fastPoint=d.precise && p.point.provider=="gps" && p.point.accuracyM<=c.highAccuracyM && speed>=c.fastSpeedMps
        val fastPair=fastPoint && lastFast?.let { q ->
            t-q.observedMs in 1_000..c.fastEvidenceSeconds*1000L &&
                q.point.coordinateSystem==p.point.coordinateSystem && TraceGeometry.feasible(q,p,c) &&
                TraceGeometry.distance(q.point,p.point)>max(5.0,(t-q.observedMs)/1000.0*c.fastSpeedMps/2.0)
        }==true
        if(c.algorithmVersion>=4 && fastPoint) lastFast=p
        if(outside) {
            if(c.algorithmVersion>=3) stableCount=0
            if(movementFirst==null || (c.algorithmVersion>=3 && t-(movementFirst?.observedMs?:t)>evidenceWindowMs())) { movementFirst=p;movementCount=1 }
            else movementCount++
            if(movementCount>=c.movementCount && t-(movementFirst?.observedMs?:t)>=c.movementConfirmSeconds*1000L) {
                state=if(if(c.algorithmVersion>=4) fastPair else fastPoint) SamplingPolicy.Motion.FAST else SamplingPolicy.Motion.MOVING
                anchor=p; movementFirst=null;movementCount=0;stableSince=t;stableCount=if(d.precise)1 else 0
            }
        } else {
            movementFirst=null;movementCount=0
            if(d.precise) {
                if(stableCount==0 || a.point.accuracyM>c.accuracyM) {
                    anchor=p;stableSince=t;stableCount=1
                } else stableCount++
                if(stableCount>=c.stableCount && t-stableSince>=c.stableSeconds*1000L) state=SamplingPolicy.Motion.STATIONARY
            }
        }
        if(c.algorithmVersion>=4 && fastPair) {
            state=SamplingPolicy.Motion.FAST
            anchor=p;movementFirst=null;movementCount=0;stableSince=t;stableCount=0
        }
        return state
    }
}

/** Streaming selection of credible precise observations. Extra segment endpoints and
 * geometric corrections may intentionally violate minimum interval. No L0 mutation. */
internal class TraceSampler(private val c: ExperimentConfig) {
    data class Selected(val candidate: TraceCandidate,val reason: String)
    private var retained: TraceCandidate?=null
    private var previousRetained: TraceCandidate?=null
    private var pending: TraceCandidate?=null
    private var lastPreciseMs: Long?=null
    fun accept(d: TraceAnalysis.Decision, motion: SamplingPolicy.Motion): List<Selected> {
        if(!d.precise) return emptyList()
        val p=d.candidate; val a=retained
        val gap=lastPreciseMs?.let { p.observedMs-it>c.gapSeconds*1000L }!=false
        lastPreciseMs=p.observedMs
        val out=mutableListOf<Selected>()
        fun add(q:TraceCandidate,why:String) {
            if(retained?.id!=q.id) { out.add(Selected(q,why));previousRetained=retained;retained=q }
        }
        if(a==null || d.segmentStart || gap) {
            pending?.let { add(it,"segment_end") }
            add(p,"segment_start");previousRetained=null;pending=null;return out
        }
        val b=pending
        if(b!=null && TraceGeometry.deviation(a.point,p.point,b.point)>c.simplifyToleranceM) add(b,"geometry")
        val last=requireNotNull(retained)
        val dt=p.observedMs-last.observedMs
        val distance=TraceGeometry.distance(last.point,p.point)
        val minDistance=max(c.sampleDistanceM.toDouble(),(last.point.accuracyM+p.point.accuracyM).toDouble())
        val target=when {
            motion==SamplingPolicy.Motion.STATIONARY -> if(p.lowPower)c.lowStationarySeconds else if(c.algorithmVersion<4 && p.charging&&c.boostCharging)c.chargingStationarySeconds else c.stationarySeconds
            p.lowPower -> c.lowPowerSeconds
            c.algorithmVersion>=4 && p.charging && c.boostCharging && motion==SamplingPolicy.Motion.FAST -> minOf(c.chargingFastSeconds,c.fastSeconds)
            c.algorithmVersion>=4 && p.charging && c.boostCharging && motion==SamplingPolicy.Motion.MOVING -> minOf(c.chargingSeconds,c.movingSeconds)
            c.algorithmVersion<4 && p.charging&&c.boostCharging -> c.chargingSeconds
            motion==SamplingPolicy.Motion.FAST -> c.fastSeconds
            else -> c.movingSeconds
        }
        val turn=previousRetained?.let { prev ->
            distance>=minDistance/2 && TraceGeometry.distance(prev.point,last.point)>=c.sampleDistanceM &&
                TraceGeometry.turn(prev.point,last.point,p.point)>=c.turnDegrees
        }==true
        if(dt>=c.minSampleSeconds*1000L && (dt>=target*1000L || distance>=minDistance || turn)) {
            add(p,if(turn)"turn" else if(distance>=minDistance)"distance" else "time");pending=null
        } else pending=p
        return out
    }
    fun finish(): Selected?=pending?.takeIf { it.id!=retained?.id }?.let {
        pending=null;retained=it;Selected(it,"session_end")
    }
}
