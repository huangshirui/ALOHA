package org.aloha.assistant.footprint

import kotlin.math.*
import org.aloha.assistant.footprint.SamplingPolicy.Motion
import org.aloha.assistant.footprint.SamplingPolicy.Request

/** Experiment V7: bounded, causal evidence model. No activity/POI classification. */
internal class V7Evidence(private val c: ExperimentConfig) {
    var last: TraceCandidate? = null
        private set
    private var anchor: TraceCandidate? = null
    private var stableSince: Long? = null
    private var stableCount = 0
    private var motionAt: Long? = null
    private var hintAt: Long? = null
    private var speed = 0.0
    private var state = Motion.UNKNOWN
    var passiveAt: Long? = null
        private set
    var previousPassive: TraceCandidate? = null
        private set

    fun hint(now: Long): Boolean {
        val newEpisode = hintAt?.let { now-it >= c.stopBoundarySeconds*1000L } != false
        hintAt=now
        if(newEpisode && state==Motion.STATIONARY) { state=Motion.UNKNOWN; stableSince=null; stableCount=0 }
        return newEpisode
    }
    fun motion(now:Long): Motion {
        val p=last ?: return Motion.UNKNOWN
        if(now-p.observedMs > c.motionEvidenceSeconds*1000L) return Motion.UNKNOWN
        if(state==Motion.MOVING || state==Motion.FAST) {
            if(motionAt?.let { now-it > max(60,c.routeMaxSeconds*2)*1000L } != false) return Motion.UNKNOWN
        }
        return state
    }
    fun speed(now:Long):Double = if(motion(now) in setOf(Motion.MOVING, Motion.FAST)) speed else 0.0
    fun hinted(now:Long)=hintAt?.let { now-it in 0..c.stopBoundarySeconds*1000L }==true
    private fun reliableSpeed(p:Observation):Double? {
        val v=p.speedMps ?: return null
        val err=p.speedAccuracyMps
        if(!v.isFinite() || v<0 || v>max(400,c.maxLandSpeedMps)) return null
        if(err!=null && (!err.isFinite() || err>max(1.0,v/2))) return null
        return v.takeIf { err!=null || p.provider=="gps" }
    }
    fun observe(p:TraceCandidate):Boolean {
        val q=p.point
        if(q.mock || p.ageMs !in 0..c.freshSeconds*1000L || q.accuracyM !in 1f..maxOf(c.v7MaxUncertaintyM*2,c.accuracyM).toFloat()) return false
        val old=last
        if(old!=null && (p.observedMs<=old.observedMs || !TraceGeometry.feasible(old,p,c))) return false
        if(c.algorithmVersion>=8 && old!=null && old.point.accuracyM<=c.highAccuracyM && q.accuracyM>c.highAccuracyM && p.observedMs-old.observedMs <= c.routeMaxSeconds*1000L && state in setOf(Motion.MOVING,Motion.FAST)) return false
        val gap=old==null || p.observedMs-old.observedMs>c.gapSeconds*1000L || old.point.coordinateSystem!=q.coordinateSystem
        if(gap) {
            anchor=p; stableSince=p.observedMs; stableCount=1; state=Motion.UNKNOWN;speed=0.0
            reliableSpeed(q)?.takeIf { it>1.5 && q.accuracyM<=c.highAccuracyM }?.let {
                speed=it;motionAt=p.observedMs;state=if(it>=c.fastSpeedMps) Motion.FAST else Motion.MOVING
            }
        }
        else if(old!=null) {
            val dt=(p.observedMs-old.observedMs)/1000.0
            val distance=TraceGeometry.distance(old.point,q)
            val adjustment=old.point.accuracyM+q.accuracyM
            val v=reliableSpeed(q)
            val pv=reliableSpeed(old.point)
            val speedPair=v!=null && pv!=null && min(v,pv)>1.0
            val displacement=distance>max(10.0,adjustment.toDouble())
            val a=anchor ?: old
            val outside=TraceGeometry.distance(a.point,q)>max(c.anchorRadiusM.toDouble(),(a.point.accuracyM+q.accuracyM).toDouble())
            if(speedPair || (displacement && dt>0 && dt<=c.routeMaxSeconds*2) || outside) {
                speed=(if(speedPair) v!! else max(0.5,(distance-adjustment)/dt.coerceAtLeast(1.0))).coerceAtMost(400.0)
                state=if(speed>=c.fastSpeedMps) Motion.FAST else Motion.MOVING
                motionAt=p.observedMs;anchor=p;stableSince=null;stableCount=0
            } else if(q.accuracyM<=c.v7MaxUncertaintyM && (v==null || v<1.0)) {
                if(stableSince==null) { stableSince=p.observedMs;anchor=p;stableCount=1 } else stableCount++
                if(stableCount>=3 && p.observedMs-stableSince!!>=c.stableSeconds*1000L) {
                    state=Motion.STATIONARY;speed=0.0
                }
            }
        }
        last=p
        if(p.independent && q.accuracyM<=c.v7MaxUncertaintyM) {
            previousPassive=p; passiveAt=p.receivedMs
        }
        // A new spatial observation satisfies a motion discovery hint only if it is newer.
        if(hintAt?.let { p.observedMs>=it }==true && q.accuracyM<=(if(c.algorithmVersion>=8)c.highAccuracyM else c.v7MaxUncertaintyM)) hintAt=null
        return true
    }
    data class Demand(val needed:Boolean,val reason:String,val accuracyM:Int,val nextMs:Long,val uncertaintyM:Double)
    fun demand(now:Long):Demand {
        val p=last ?: return Demand(true,"no_position",c.v7MaxUncertaintyM,now,Double.POSITIVE_INFINITY)
        val age=(now-p.observedMs).coerceAtLeast(0)
        val m=motion(now)
        val movement=m==Motion.MOVING || m==Motion.FAST
        val hint=hintAt?.let { (it>p.observedMs || c.algorithmVersion>=8) && now-it in 0..c.stopBoundarySeconds*1000L }==true
        val v=speed(now)
        val spacing=if(c.algorithmVersion>=8)c.routeSpacingM.toDouble() else max(c.routeSpacingM.toDouble(),min(200.0,v*8))
        val horizon=when {
            hint -> 0L
            m==Motion.STATIONARY -> c.v7StationaryCheckSeconds*1000L
            movement -> if(c.algorithmVersion>=8) V8Interval.routeDeadlineMs(v,c.routeSpacingM,c.routeMaxSeconds) else min(c.routeMaxSeconds*1000L,(1000.0*spacing/max(1.0,v)).toLong()).coerceAtLeast(5_000)
            else -> min(c.stopBoundarySeconds,c.routeMaxSeconds)*1000L
        }
        val target=if(c.algorithmVersion>=8 && (movement || hint)) c.highAccuracyM else if(movement) min(c.v7MaxUncertaintyM,max(25,(spacing*0.75).toInt())) else max(c.v7MaxUncertaintyM,c.anchorRadiusM)
        val growth=if(movement) v*age/1000.0 else if(hint) age/1000.0 else 0.0
        val uncertainty=p.point.accuracyM+growth
        val stale=age>=(if(c.algorithmVersion>=8 && movement) (horizon-3_000).coerceAtLeast(1_000) else horizon)
        val poor=p.point.accuracyM>target
        val uncertaintyExceeded=movement && uncertainty>target+spacing
        val needed=hint || stale || poor || uncertaintyExceeded
        val reason=when { hint -> "boundary"; poor -> "accuracy"; uncertaintyExceeded -> "uncertainty"; stale -> if(movement) "route_deadline" else "position_deadline";else -> "satisfied" }
        return Demand(needed,reason,target,p.observedMs+horizon,uncertainty)
    }
}

/** Controller owns only request decisions; observations may satisfy demand without storage. */
internal class V7Policy(private val started:Long, private val c:ExperimentConfig) {
    val evidence=V7Evidence(c)
    val history=Request.entries.filter { it!=Request.PASSIVE }.associateWith { SamplingPolicy.ProviderHistory(retryAt=started) }
    var request=Request.PASSIVE
        private set
    var since=started
        private set
    var nextProbe=started
        private set
    var reason="initial"
        private set
    var lastResult:SamplingPolicy.ProbeResult?=null
        private set
    var limitMs=0L
        private set
    var globalUntil=started
        private set
    var globalStreak=0
        private set
    var targetAccuracy=c.v7MaxUncertaintyM
        private set
    private val failed=mutableSetOf<Request>()
    private val gpsUsage=ArrayDeque<Pair<Long,Long>>()
    private var direct:Triple<String,Float,Long>?=null
    private var passiveBefore:Long?=null
    private var lastGlobalBreak=started-60_000
    private var passivePair:TraceCandidate?=null

    fun hint(now:Long):Boolean {
        val fresh=evidence.hint(now)
        // A new episode can shorten overall wait, not each failed provider's cooldown.
        if(fresh && now>=lastGlobalBreak+60_000 && globalUntil>now) {
            globalUntil=now;lastGlobalBreak=now
        }
        return fresh
    }
    fun observe(p:TraceCandidate) {
        val accepted=evidence.observe(p)
        if(!accepted) return
        if(p.independent && p.point.accuracyM<=c.highAccuracyM && p.point.provider=="gps") {
            val prev=passivePair
            passivePair=p
            if(prev!=null && p.observedMs-prev.observedMs in 1_000..c.gpsConsistencyWindowSeconds*1000L &&
                TraceGeometry.feasible(prev,p,c)) {
                val h=history.getValue(Request.GPS)
                if(h.retryAt>p.receivedMs || h.backoffStreak>0) h.passiveRecoveries++
                h.retryAt=min(h.retryAt,p.receivedMs);h.backoffStreak=0
            }
        }
        if(!evidence.demand(p.receivedMs).needed) { globalStreak=0;globalUntil=p.receivedMs;failed.clear() }
    }
    fun directFix(observedAt:Long, receivedAt:Long, provider:String, accuracy:Float):Boolean {
        if(request==Request.PASSIVE || observedAt<since || receivedAt<since || !accuracy.isFinite() ||
            accuracy !in 1f..targetAccuracy.toFloat() ||
            (request!=Request.FUSED && !provider.equals(request.name,true))) return false
        if(direct==null || accuracy<direct!!.second) direct=Triple(provider,accuracy,receivedAt-since)
        return true
    }
    fun gpsUsed(now:Long):Long {
        while(gpsUsage.isNotEmpty() && now-gpsUsage.first().first>=3_600_000) gpsUsage.removeFirst()
        return gpsUsage.sumOf { it.second } + if(request==Request.GPS) min(limitMs,now-since).coerceAtLeast(0) else 0
    }
    fun tick(now:Long, charging:Boolean, low:Boolean, available:Set<Request>):Request {
        val d=evidence.demand(now)
        if(request!=Request.PASSIVE) {
            val elapsed=now-since
            val external=evidence.passiveAt?.let { it>=since && it!=passiveBefore }==true
            // Keep a bounded GPS burst while predicted next fix is imminent; otherwise stop once sufficient.
            val imminent=d.nextMs-now<=8_000 && evidence.motion(now) in setOf(Motion.MOVING,Motion.FAST)
            val satisfied=(!d.needed && (direct!=null || external || evidence.last?.receivedMs?.let { it>=since }==true))
            val minRun=if(c.algorithmVersion>=8 && request==Request.GPS && !external && evidence.motion(now) in setOf(Motion.MOVING,Motion.FAST)) 20_000 else if(request==Request.GPS && imminent && !external) 10_000 else 3_000
            if(request !in available || elapsed>=limitMs || (satisfied && elapsed>=minRun && (!imminent || external || low))) {
                val r=request;val h=history.getValue(r);val good=direct
                if(r==Request.GPS) gpsUsage.addLast(now to min(limitMs,elapsed).coerceAtLeast(0))
                val outcome=when {
                    good!=null -> {
                        h.successes++;h.failures=0;h.backoffStreak=0;h.retryAt=now;h.lastSuccess=now;h.accuracyM=good.second;h.latencyMs=good.third
                        failed.clear();globalStreak=0;globalUntil=now
                        "usable_direct"
                    }
                    satisfied -> { failed.clear();globalStreak=0;globalUntil=now;"satisfied_by_other_callback" }
                    r !in available -> "unavailable"
                    else -> {
                        h.failures++;h.backoffStreak=min(10,h.backoffStreak+1)
                        h.retryAt=now+min(c.maxBackoffSeconds.toLong(),c.initialBackoffSeconds.toLong()*(1L shl (h.backoffStreak-1)))*1000
                        failed.add(r)
                        if(available.isNotEmpty() && available.all { it in failed || history.getValue(it).retryAt>now }) {
                            globalStreak=min(10,globalStreak+1)
                            globalUntil=now+min(c.v7GlobalMaxBackoffSeconds.toLong(),c.v7GlobalBackoffSeconds.toLong()*(1L shl (globalStreak-1)))*1000
                            failed.clear()
                        }
                        "no_usable_direct_fix"
                    }
                }
                lastResult=SamplingPolicy.ProbeResult(outcome,r,good?.first,good?.second,good?.third)
                request=Request.PASSIVE;nextProbe=now+3_000
            }
            return request
        }
        if(!d.needed || now<nextProbe || now<globalUntil) { reason=if(now<globalUntil)"global_backoff" else d.reason;return request }
        // Independent passive supply may bridge a slight deadline miss, never indefinitely.
        val passive=evidence.passiveAt
        if(passive!=null && now-passive<c.v7PassiveGraceSeconds*1000L && now-d.nextMs<c.v7PassiveGraceSeconds*1000L &&
            d.reason!="boundary" && d.reason!="accuracy") { reason="passive_grace";return request }
        val eligible=available.filter { now>=history.getValue(it).retryAt }
        if(eligible.isEmpty()) { reason="provider_backoff";return request }
        val budget=(if(charging && !low)c.v7ChargingGpsBudgetSecondsPerHour else if(low)c.v7GpsBudgetSecondsPerHour/2 else c.v7GpsBudgetSecondsPerHour)*1000L
        val overBudget=gpsUsed(now)>=budget
        // Simple explainable prior: favor the least costly source expected to meet the actual target.
        // Historic successes/failures smooth the probability; use bounded cost proxies, not claimed mAh.
        fun score(r:Request):Double {
            val h=history.getValue(r)
            val prior=when(r){Request.GPS->15.0;Request.FUSED->40.0;else->90.0}
            val recent=h.lastSuccess?.let { now-it<=c.providerHistorySeconds*1000L }==true
            val expected=if(recent) h.accuracyM?.toDouble() ?: prior else prior
            val probability=(h.successes+2.0)/(h.attempts+4.0) / (1+h.backoffStreak)
            val fit=min(1.0,d.accuracyM/expected).pow(2)
            val cost=when(r){Request.GPS->if(charging&&!low) 2.0 else 4.0;Request.FUSED->1.4;else->1.0}
            val latency=(h.latencyMs?:if(r==Request.GPS)8_000L else 2_000L)/1000.0
            val budgetPenalty=if(r==Request.GPS && overBudget) 0.12 else 1.0
            val qualityWeight=if(c.algorithmVersion>=8 && d.accuracyM<=c.highAccuracyM && r==Request.GPS) 4.0 else 1.0
            return probability*fit*budgetPenalty*qualityWeight/(cost*(1+latency/20))
        }
        // Try unfailed sources first; if all alternatives fail, budget is soft for important demand.
        val r=(eligible.filter { it !in failed }.ifEmpty { eligible }).maxByOrNull(::score) ?: return request
        request=r;since=now;direct=null;passiveBefore=passive;targetAccuracy=d.accuracyM
        limitMs=(if(r==Request.GPS && c.algorithmVersion>=8 && d.accuracyM<=c.highAccuracyM && !low && !overBudget) max(c.gpsProbeSeconds,60) else if(r==Request.GPS)c.gpsProbeSeconds else c.networkProbeSeconds)*1000L
        history.getValue(r).attempts++
        reason="v"+c.algorithmVersion+"_"+d.reason+"_"+r.name.lowercase()
        return request
    }
}

/** Admission before immutable L0 storage. All eligible observations still feed acquisition. */
internal class V7Admission(private val c:ExperimentConfig) {
    private var last:TraceCandidate?=null
    private var previous:TraceCandidate?=null
    var reason="first"
        private set
    fun allow(p:TraceCandidate, motion:Motion):Boolean {
        val a=last;val q=p.point
        fun keep(why:String):Boolean { previous=last;last=p;reason=why;return true }
        if(a==null) return keep("first")
        if(p.observedMs<=a.observedMs) return false
        val dt=p.observedMs-a.observedMs
        if(a.point.coordinateSystem!=q.coordinateSystem || dt>c.gapSeconds*1000L) return keep("gap")
        val moving=motion==Motion.MOVING || motion==Motion.FAST
        val distance=TraceGeometry.distance(a.point,q)
        val spacing=if(c.algorithmVersion>=8)c.routeSpacingM.toDouble() else max(c.routeSpacingM.toDouble(),min(200.0,(q.speedMps?:0.0)*8))
        val credibleDistance=distance>=max(spacing,(a.point.accuracyM+q.accuracyM).toDouble())
        if(q.accuracyM<a.point.accuracyM*0.55 && dt>=1_000) return keep("quality_gain")
        val turn=previous?.let { b ->
            TraceGeometry.distance(b.point,a.point)>max(10.0,b.point.accuracyM+a.point.accuracyM.toDouble()) &&
                distance>max(10.0,a.point.accuracyM+q.accuracyM.toDouble()) &&
                TraceGeometry.turn(b.point,a.point,q)>=c.turnDegrees
        }==true
        val courseTurn=a.point.bearingDeg?.let { old -> q.bearingDeg?.let { current ->
            q.speedMps?.let { it>1.5 }==true && q.bearingAccuracyDeg?.let { it<=20 }==true &&
                abs((current-old+540)%360-180)>=c.turnDegrees && distance>=max(10.0,q.accuracyM.toDouble())
        }}==true
        if(dt>=2_000 && (turn || courseTurn)) return keep("turn")
        if(credibleDistance && dt>=2_000) return keep("distance")
        val deadline=if(motion==Motion.STATIONARY)c.v7StationaryCheckSeconds else if(moving)c.routeMaxSeconds else c.stopBoundarySeconds
        if(c.algorithmVersion>=8 && moving && q.accuracyM>c.highAccuracyM && a.point.accuracyM<=c.highAccuracyM && dt<deadline*1000L) return false
        if(dt>=deadline*1000L) return keep("time")
        return false
    }
}
