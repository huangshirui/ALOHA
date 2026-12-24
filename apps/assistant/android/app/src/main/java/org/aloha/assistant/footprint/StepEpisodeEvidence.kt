package org.aloha.assistant.footprint

/** Raw platform count is stored independently. A bounded scheduling hint is derived
 * from fresh, monotonic counter changes, never a reconstructed walking distance. */
internal class StepEpisodeEvidence(private val c:ExperimentConfig) {
    private var lastCount:Long?=null
    private var lastObserved:Long?=null
    private var accumulated=0L
    private var emitted=false
    fun accept(count:Long, observedMs:Long, receivedMs:Long):Boolean {
        if(count<0 || observedMs<0 || receivedMs<observedMs) return false
        val prev=lastCount
        val prior=lastObserved
        if(prior!=null && observedMs<=prior && count>=(prev?:0L)) return false
        lastCount=count;lastObserved=observedMs
        if(prev==null || prior==null || count<prev || observedMs<prior) {
            accumulated=0;emitted=false
            return false
        }
        if(observedMs-prior>c.stepEpisodeIdleSeconds*1000L) { accumulated=0;emitted=false }
        // Batched, very old observations remain L0 but must not wake GPS now.
        if(receivedMs-observedMs>maxOf(15L,c.stepBatchSeconds*2L)*1000L) return false
        val delta=count-prev
        if(delta<=0) return false
        accumulated+=delta
        if(!emitted && accumulated>=c.stepEpisodeMinSteps) { emitted=true;return true }
        return false
    }
}
