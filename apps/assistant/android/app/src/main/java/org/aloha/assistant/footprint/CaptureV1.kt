package org.aloha.assistant.footprint

/** Shared acquisition cache and durable L0 admission. No Trace/L1 policy.
 * Consumers call on their acquisition executor. Transport must supply verified session/scope.
 */
internal class CaptureV1(private val store:FootprintStore) {
    private var position:Observation?=null
    fun received(value:Observation) {
        if(!value.mock && value.accuracyM.isFinite() && value.accuracyM>0 &&
            (position==null || value.elapsedNanos>=position!!.elapsedNanos)) position=value
    }
    fun cachedPosition(nowNanos:Long,maxAgeNanos:Long,maxAccuracyM:Float):Observation? =
        position?.takeIf { nowNanos-it.elapsedNanos in 0..maxAgeNanos && it.accuracyM<=maxAccuracyM }
    fun persistPosition(id:String,json:String)=store.append(id,json)
    fun persistEvent(id:String,json:String)=store.appendDiagnostic(id,json)
    /** Invoked by an authorized background upload job, not on the sensor handler.
     * Explicit durable ACK only; retrying an unacknowledged ID is expected.
     */
    fun uploadBatch(scope:String,transport:Transport,limit:Int=100):Int {
        val batch=store.pending(scope,limit)
        if(batch.isEmpty())return 0
        val ack=transport.send(batch)
        store.acknowledge(scope,batch.map { it.id }.toSet(),ack)
        return ack.size
    }
    // Production Perception path freezes the batch before I/O and commits ACK atomically.
    // The original uploadBatch is retained only as a local experiment; do not schedule it.
    fun uploadPending(scope:String,transport:PerceptionTransport):TraceBatch? {
        val batch=store.syncBatch(scope)?:return null
        store.finishBatch(scope,batch,transport.send(batch))
        return batch
    }
    fun interface Transport {
        fun send(batch:List<FootprintStore.Pending>):Set<String>
    }
}
