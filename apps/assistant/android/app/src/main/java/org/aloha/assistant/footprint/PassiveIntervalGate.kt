package org.aloha.assistant.footprint

/** Admission of unique passive receipts only, before writing raw L0. Direct callbacks,
 * duplicate attribution and structurally valid but unschedulable diagnostics are independent. */
internal class PassiveIntervalGate(private val config: ExperimentConfig) {
    private data class Key(val source:String,val provider:String,val coordinateSystem:String)
    private val last=mutableMapOf<Key,Long>()
    fun allow(point:Observation, passive:Boolean, now:Long, eligible:Boolean):Boolean {
        if(config.algorithmVersion<6 || !config.enforcePassiveInterval ||
            config.passiveIntervalSeconds==0 || !passive || !eligible) return true
        val key=Key(point.source,point.provider,point.coordinateSystem)
        if(last[key]?.let { now-it<config.passiveIntervalSeconds*1000L }==true) return false
        last[key]=now
        return true
    }
}
