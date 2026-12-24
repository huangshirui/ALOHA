package org.aloha.assistant.footprint

import kotlin.math.*

/** Rebuildable local validation output. Coordinates in synthetic samples never become L0. */
internal object L1Trace {
    data class Point(val id:String,val t:Long,val epoch:Long,val obs:Observation)
    data class Sample(val lat:Double,val lon:Double,val epoch:Long,val accuracy:Double,val refs:List<String>,val interpolated:Boolean)
    data class Gap(val from:Point,val to:Point,val reason:String)
    data class Stop(val points:List<Point>,val center:Point,val radiusM:Double,val startUncertaintyMs:Long?,val endUncertaintyMs:Long?)
    data class Move(val points:List<Point>,val samples:List<Sample>,val distanceM:Double,val speedMps:Double,val mode:String)
    data class Result(val stops:List<Stop>,val moves:List<Move>,val gaps:List<Gap>,val isolated:List<Point>)
    private fun distance(a:Point,b:Point)=TraceGeometry.distance(a.obs,b.obs)
    fun build(input:List<Point>,c:ExperimentConfig, runtimeGaps:List<LongRange> = emptyList()):Result {
        val points=input.distinctBy { it.id }.sortedBy { it.t }
        val gaps=mutableListOf<Gap>();val stops=mutableListOf<Stop>();val moves=mutableListOf<Move>();val isolated=mutableListOf<Point>()
        val chunks=mutableListOf<MutableList<Point>>()
        var previous:Point?=null
        for(p in points) {
            val a=previous
            val reason=when {
                a==null -> null
                a.obs.coordinateSystem!=p.obs.coordinateSystem -> "coordinate_system_change"
                runtimeGaps.any { it.first<p.t && it.last>a.t } -> "runtime_gap"
                p.t-a.t>c.gapSeconds*1000L -> "location_gap"
                p.t<a.t || distance(a,p)>a.obs.accuracyM+p.obs.accuracyM+c.maxLandSpeedMps*((p.t-a.t)/1000.0).coerceAtLeast(0.1) -> "inconsistent_path"
                else -> null
            }
            if(a==null || reason!=null) {
                if(a!=null && reason!=null) gaps.add(Gap(a,p,reason))
                chunks.add(mutableListOf())
            }
            chunks.last().add(p);previous=p
        }
        for(chunk in chunks) {
            var i=0;var movingStart=0
            while(i<chunk.size) {
                val a=chunk[i]
                if(a.obs.accuracyM>c.v7MaxUncertaintyM || (a.obs.speedMps?:0.0)>2.0) { i++;continue }
                var j=i+1
                while(j<chunk.size) {
                    val p=chunk[j]
                    val within=distance(a,p)<=max(c.anchorRadiusM.toDouble(),(a.obs.accuracyM+p.obs.accuracyM).toDouble())
                    if(!within || p.obs.accuracyM>c.v7MaxUncertaintyM || (p.obs.speedMps?:0.0)>2.0) break
                    j++
                }
                if(j-i>=3 && chunk[j-1].t-a.t>=c.stopConfirmSeconds*1000L) {
                    if(i>movingStart) addMove(chunk.subList(movingStart,i+1),c,moves,isolated)
                    val group=chunk.subList(i,j).toList()
                    val center=group.minByOrNull { it.obs.accuracyM }!!
                    val radius=group.maxOf { distance(center,it)+it.obs.accuracyM }
                    stops.add(Stop(group,center,radius,chunk.getOrNull(i-1)?.let { a.t-it.t },
                        chunk.getOrNull(j)?.let { it.t-group.last().t }))
                    movingStart=j-1;i=j
                } else i++
            }
            if(movingStart<chunk.size) addMove(chunk.subList(movingStart,chunk.size),c,moves,isolated)
        }
        return Result(stops,moves,gaps,isolated)
    }
    private fun addMove(p:List<Point>,c:ExperimentConfig, output:MutableList<Move>,isolated:MutableList<Point>) {
        if(p.size<2) { isolated.addAll(p);return }
        val length=p.zipWithNext().sumOf { (a,b)->distance(a,b) }
        val net=distance(p.first(),p.last())
        val evidence=p.zipWithNext().any { (a,b)->distance(a,b)>a.obs.accuracyM+b.obs.accuracyM }
        if(!evidence && net<=max(c.anchorRadiusM.toDouble(),p.first().obs.accuracyM+p.last().obs.accuracyM.toDouble())) {
            isolated.addAll(p);return
        }
        val seconds=(p.last().t-p.first().t)/1000.0
        val speed=if(seconds>0)length/seconds else 0.0
        val speeds=p.mapNotNull { q -> q.obs.speedMps?.takeIf { it.isFinite() && it>=0 && (q.obs.speedAccuracyMps?:0.0)<=3 } }.sorted()
        val median=speeds.getOrNull(speeds.size/2) ?: speed
        val mode=when { median>=70 -> "high_speed_unknown";median>=5 -> "vehicle_candidate";median in 0.4..2.5 -> "walking_candidate";else -> "unknown" }
        output.add(Move(p.toList(),resample(p,c.routeSpacingM.toDouble(),c.turnDegrees),length,speed,mode))
    }
    private fun observed(p:Point)=Sample(p.obs.latitude,p.obs.longitude,p.epoch,p.obs.accuracyM.toDouble(),listOf(p.id),false)
    /** Resample only within observed segments; never cross a gap; keep observed corners. */
    fun resample(p:List<Point>,spacing:Double,turnDegrees:Int):List<Sample> {
        if(p.isEmpty()) return emptyList()
        val out=mutableListOf(observed(p.first()));var remaining=spacing
        for(i in 1 until p.size) {
            val a=p[i-1];val b=p[i];val d=distance(a,b)
            var at=remaining
            // Bound output on pathological long segments.
            val effectiveSpacing=max(spacing,d/2000.0)
            while(d>0 && at<d-0.01) {
                val f=at/d
                val lonDelta=(b.obs.longitude-a.obs.longitude+540)%360-180
                out.add(Sample(a.obs.latitude+(b.obs.latitude-a.obs.latitude)*f,
                    (a.obs.longitude+lonDelta*f+540)%360-180,
                    a.epoch+((b.epoch-a.epoch)*f).toLong(),
                    max(a.obs.accuracyM,b.obs.accuracyM).toDouble(),listOf(a.id,b.id),true))
                at+=effectiveSpacing
            }
            remaining=if(at>=d) (at-d).coerceAtLeast(0.01) else spacing
            val corner=i==p.lastIndex || (distance(a,b)>max(10.0,a.obs.accuracyM+b.obs.accuracyM.toDouble()) &&
                distance(b,p[i+1])>max(10.0,b.obs.accuracyM+p[i+1].obs.accuracyM.toDouble()) &&
                TraceGeometry.turn(a.obs,b.obs,p[i+1].obs)>=turnDegrees)
            if(corner) { out.add(observed(b));remaining=spacing }
        }
        return out
    }
}
