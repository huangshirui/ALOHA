package org.aloha.assistant.footprint

import android.content.Context
import org.json.JSONObject

/** Values are frozen per session. Configuration changes never restart collection. */
internal data class ExperimentConfig(
    val mode: Mode = Mode.ADAPTIVE,
    val useModernRequests: Boolean = true,
    val preferFused: Boolean = true,
    val usePassive: Boolean = true,
    val useMotionSensor: Boolean = true,
    val wakeCheckSeconds: Int = 120,
    val movingSeconds: Int = 20,
    val fastSeconds: Int = 8,
    val stationarySeconds: Int = 180,
    val lowPowerSeconds: Int = 45,
    val chargingSeconds: Int = 8,
    val gpsProbeSeconds: Int = 30,
    val networkProbeSeconds: Int = 20,
    val intervalSeconds: Int = 5,
    val accuracyM: Int = 50,
    val anchorRadiusM: Int = 35,
    val stableSeconds: Int = 120,
    val fastSpeedMps: Int = 8
) {
    enum class Mode { ADAPTIVE, CONTINUOUS_GPS, PASSIVE_ONLY }
    init {
        require(mode != Mode.PASSIVE_ONLY || usePassive)
        require(wakeCheckSeconds == 0 || wakeCheckSeconds in 60..900)
        require(movingSeconds in 5..120 && fastSeconds in 3..120 && stationarySeconds in 30..900)
        require(lowPowerSeconds in 5..300 && chargingSeconds in 3..120)
        require(gpsProbeSeconds in 5..120 && networkProbeSeconds in 5..120)
        require(intervalSeconds in 1..30 && accuracyM in 10..200 && anchorRadiusM in 10..200)
        require(stableSeconds in 30..600 && fastSpeedMps in 3..30)
    }
    fun json() = JSONObject().apply {
        put("mode", mode.name)
        put("useModernRequests", useModernRequests)
        put("preferFused", preferFused)
        put("usePassive", usePassive)
        put("useMotionSensor", useMotionSensor)
        put("wakeCheckSeconds", wakeCheckSeconds)
        put("movingSeconds", movingSeconds)
        put("fastSeconds", fastSeconds)
        put("stationarySeconds", stationarySeconds)
        put("lowPowerSeconds", lowPowerSeconds)
        put("chargingSeconds", chargingSeconds)
        put("gpsProbeSeconds", gpsProbeSeconds)
        put("networkProbeSeconds", networkProbeSeconds)
        put("intervalSeconds", intervalSeconds)
        put("accuracyM", accuracyM)
        put("anchorRadiusM", anchorRadiusM)
        put("stableSeconds", stableSeconds)
        put("fastSpeedMps", fastSpeedMps)
    }
    companion object {
        fun legacy() = ExperimentConfig(useModernRequests = false, preferFused = false,
            wakeCheckSeconds = 0, fastSeconds = 20)
        fun continuous() = ExperimentConfig(mode = Mode.CONTINUOUS_GPS, usePassive = false,
            useMotionSensor = false, preferFused = false, intervalSeconds = 5, wakeCheckSeconds = 0)
        fun passive() = ExperimentConfig(mode = Mode.PASSIVE_ONLY, useMotionSensor = false, wakeCheckSeconds = 0)
        fun parse(obj: JSONObject): ExperimentConfig {
            val defaults = ExperimentConfig()
            val keys = defaults.json().keys().asSequence().toSet()
            require(obj.keys().asSequence().all { it in keys }) { "Unknown configuration field" }
            for (key in keys) {
                if (!obj.has(key)) continue
                val expected = defaults.json().get(key)
                val supplied = obj.get(key)
                require(when (expected) {
                    is Boolean -> supplied is Boolean
                    is Int -> supplied is Int
                    is String -> supplied is String
                    else -> false
                }) { "Invalid value type: $key" }
            }
            return ExperimentConfig(
                Mode.valueOf(obj.optString("mode", defaults.mode.name)),
                obj.optBoolean("useModernRequests", defaults.useModernRequests),
                obj.optBoolean("preferFused", defaults.preferFused),
                obj.optBoolean("usePassive", defaults.usePassive),
                obj.optBoolean("useMotionSensor", defaults.useMotionSensor),
                obj.optInt("wakeCheckSeconds", defaults.wakeCheckSeconds),
                obj.optInt("movingSeconds", defaults.movingSeconds),
                obj.optInt("fastSeconds", defaults.fastSeconds),
                obj.optInt("stationarySeconds", defaults.stationarySeconds),
                obj.optInt("lowPowerSeconds", defaults.lowPowerSeconds),
                obj.optInt("chargingSeconds", defaults.chargingSeconds),
                obj.optInt("gpsProbeSeconds", defaults.gpsProbeSeconds),
                obj.optInt("networkProbeSeconds", defaults.networkProbeSeconds),
                obj.optInt("intervalSeconds", defaults.intervalSeconds),
                obj.optInt("accuracyM", defaults.accuracyM),
                obj.optInt("anchorRadiusM", defaults.anchorRadiusM),
                obj.optInt("stableSeconds", defaults.stableSeconds),
                obj.optInt("fastSpeedMps", defaults.fastSpeedMps)
            )
        }
        fun load(context: Context): ExperimentConfig = parse(JSONObject(
            context.getSharedPreferences("footprint-experiment", Context.MODE_PRIVATE)
                .getString("config", "{}") ?: "{}"))
        fun save(context: Context, config: ExperimentConfig): Boolean =
            context.getSharedPreferences("footprint-experiment", Context.MODE_PRIVATE)
                .edit().putString("config", config.json().toString()).commit()
    }
}
