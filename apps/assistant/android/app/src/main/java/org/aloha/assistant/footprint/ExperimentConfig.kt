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
    val movingSeconds: Int = 15,
    val fastSeconds: Int = 8,
    val stationarySeconds: Int = 180,
    val lowPowerSeconds: Int = 45,
    val chargingSeconds: Int = 8,
    val gpsProbeSeconds: Int = 30,
    val networkProbeSeconds: Int = 20,
    val intervalSeconds: Int = 5,
    val accuracyM: Int = 50,
    val anchorRadiusM: Int = 60,
    val stableSeconds: Int = 120,
    val fastSpeedMps: Int = 8,
    val algorithmVersion: Int = 7,
    val useGps: Boolean = true,
    val useNetwork: Boolean = true,
    val highAccuracyM: Int = 25,
    val coarseAccuracyM: Int = 1000,
    val freshSeconds: Int = 10,
    val confirmationSeconds: Int = 30,
    val maxLandSpeedMps: Int = 120,
    val gapSeconds: Int = 180,
    val stableCount: Int = 3,
    val movementCount: Int = 2,
    val movementConfirmSeconds: Int = 5,
    val minSampleSeconds: Int = 5,
    val sampleDistanceM: Int = 25,
    val turnDegrees: Int = 35,
    val simplifyToleranceM: Int = 25,
    val initialBackoffSeconds: Int = 30,
    val maxBackoffSeconds: Int = 300,
    val backoffMultiplier: Int = 2,
    val lowBatteryPercent: Int = 20,
    val lowStationarySeconds: Int = 300,
    val chargingStationarySeconds: Int = 180,
    val boostCharging: Boolean = true,
    val respectPowerSave: Boolean = true,
    val motionEvidenceSeconds: Int = 600,
    val motionRecheckSeconds: Int = 120,
    val motionRecheckIntervalSeconds: Int = 10,
    val motionGpsVerificationSignals: Int = 2,
    val motionGpsVerificationMinSpacingSeconds: Int = 15,
    val providerHistorySeconds: Int = 600,
    val motionRecheckCooldownSeconds: Int = 180,
    val motionRecheckMaxProbes: Int = 3,
    val boundedGpsVerificationCooldownSeconds: Int = 600,
    val gpsConsistencyWindowSeconds: Int = 45,
    val slowConsistencySpeedMps: Int = 4,
    val fastGpsBackoffSeconds: Int = 60,
    val fastGpsProbeSeconds: Int = 45,
    val fastGpsMinRunSeconds: Int = 15,
    val chargingFastSeconds: Int = 5,
    val chargingIntervalSeconds: Int = 2,
    val fastEvidenceSeconds: Int = 60,
    val movingGpsMinRunSeconds: Int = 15,
    val preferHighAccuracyMoving: Boolean = true,
    val passiveIntervalSeconds: Int = 5,
    val useStepCounter: Boolean = true,
    val stepBatchSeconds: Int = 10,
    val stepEpisodeIdleSeconds: Int = 60,
    val stepEpisodeMinSteps: Int = 5,
    val discoveryWindowSeconds: Int = 60,
    val discoveryGpsCooldownSeconds: Int = 180,
    val discoveryDisplacementM: Int = 25,
    val useGnssStatus: Boolean = true,
    val gnssStatusIntervalSeconds: Int = 10,
    val enforcePassiveInterval: Boolean = true,
    val stepGpsFailureThreshold: Int = 2,
    val stepGpsMaxCooldownSeconds: Int = 900,
    // V7 targets, not activity-specific request cadences.
    val routeSpacingM: Int = 50,
    val routeMaxSeconds: Int = 30,
    val stopBoundarySeconds: Int = 120,
    val stopConfirmSeconds: Int = 300,
    val v7StationaryCheckSeconds: Int = 150,
    val v7MaxUncertaintyM: Int = 75,
    val v7GlobalBackoffSeconds: Int = 60,
    val v7GlobalMaxBackoffSeconds: Int = 900,
    val v7PassiveGraceSeconds: Int = 10,
    val v7GpsBudgetSecondsPerHour: Int = 300,
    val v7ChargingGpsBudgetSecondsPerHour: Int = 900,
    val v7RuntimeGapSeconds: Int = 300
) {
    enum class Mode { ADAPTIVE, CONTINUOUS_GPS, PASSIVE_ONLY }
    init {
        require(routeSpacingM in 10..300 && routeMaxSeconds in 10..120)
        require(stopBoundarySeconds in 30..300 && stopConfirmSeconds in 60..900)
        require(v7StationaryCheckSeconds in 60..900 && v7MaxUncertaintyM in 25..300)
        require(v7GlobalBackoffSeconds in 15..300 && v7GlobalMaxBackoffSeconds in v7GlobalBackoffSeconds..3600)
        require(v7PassiveGraceSeconds in 0..30)
        require(v7GpsBudgetSecondsPerHour in 60..3600 && v7ChargingGpsBudgetSecondsPerHour in v7GpsBudgetSecondsPerHour..3600)
        require(v7RuntimeGapSeconds in 120..1800)
        require(mode != Mode.PASSIVE_ONLY || usePassive)
        require(mode != Mode.CONTINUOUS_GPS || useGps)
        require(algorithmVersion in 1..8)
        require(highAccuracyM in 5..accuracyM && coarseAccuracyM in accuracyM..5000)
        require(freshSeconds in 1..60 && confirmationSeconds in 10..120)
        require(maxLandSpeedMps in 30..400 && gapSeconds in 60..900 && confirmationSeconds < gapSeconds)
        require(stableCount in 2..10 && movementCount in 2..10 && movementConfirmSeconds in 1..60)
        require(minSampleSeconds in 1..30 && sampleDistanceM in 5..200)
        require(turnDegrees in 10..120 && simplifyToleranceM in 5..100)
        require(initialBackoffSeconds in 5..120 && maxBackoffSeconds in initialBackoffSeconds..900 && backoffMultiplier in 1..4)
        require(lowBatteryPercent in 5..50 && lowStationarySeconds in 30..900 && chargingStationarySeconds in 30..900)
        require(wakeCheckSeconds == 0 || wakeCheckSeconds in 60..900)
        require(movingSeconds in 5..120 && fastSeconds in 3..120 && stationarySeconds in 30..900)
        require(lowPowerSeconds in 5..300 && chargingSeconds in 3..120)
        require(gpsProbeSeconds in 5..120 && networkProbeSeconds in 5..120)
        require(intervalSeconds in 1..30 && accuracyM in 10..200 && anchorRadiusM in 10..200)
        require(stableSeconds in 30..600 && fastSpeedMps in 3..30)
        require(motionEvidenceSeconds in 60..3600 && motionRecheckSeconds in 10..600)
        require(providerHistorySeconds in 60..3600)
        require(motionRecheckCooldownSeconds in 30..1800 && motionRecheckMaxProbes in 1..20)
        require(boundedGpsVerificationCooldownSeconds in 60..3600)
        require(gpsConsistencyWindowSeconds in 10..120 && slowConsistencySpeedMps in 2..10)
        require(fastGpsBackoffSeconds in 5..900 && fastGpsProbeSeconds in 5..120)
        require(fastGpsMinRunSeconds in 5..fastGpsProbeSeconds)
        require(chargingFastSeconds in 3..120 && chargingIntervalSeconds in 1..30)
        require(fastEvidenceSeconds in 10..180)
        require(movingGpsMinRunSeconds in 5..120)
        if(algorithmVersion>=5 && mode==Mode.ADAPTIVE) require(movingGpsMinRunSeconds<=gpsProbeSeconds)
        require(passiveIntervalSeconds in 0..60 && stepBatchSeconds in 1..60)
        require(stepEpisodeIdleSeconds in 20..300 && stepEpisodeMinSteps in 1..30)
        require(discoveryWindowSeconds in 15..180 && discoveryGpsCooldownSeconds in 60..900)
        require(discoveryDisplacementM in 10..100 && gnssStatusIntervalSeconds in 2..60)
        require(stepGpsFailureThreshold in 1..10 && stepGpsMaxCooldownSeconds in 60..3600)
        if(algorithmVersion>=6) require(stepGpsMaxCooldownSeconds>=discoveryGpsCooldownSeconds)
        require(motionRecheckIntervalSeconds in 5..60 && motionRecheckIntervalSeconds <= motionRecheckSeconds)
        require(motionGpsVerificationSignals in 2..10)
        require(motionGpsVerificationMinSpacingSeconds in 5..60 && motionGpsVerificationMinSpacingSeconds < motionRecheckSeconds)
        if (algorithmVersion >= 3) require(motionEvidenceSeconds >
            maxOf(stationarySeconds, lowStationarySeconds, chargingStationarySeconds) +
                maxOf(gpsProbeSeconds, networkProbeSeconds, if(algorithmVersion>=4) fastGpsProbeSeconds else 0) + confirmationSeconds + 10) {
            "motionEvidenceSeconds must exceed the stationary refresh and confirmation budget"
        }
    }
    fun label(): String = when (this) {
        v8() -> "V8 路线质量 / Route quality"
        ExperimentConfig() -> "V7 信息需求 / Information demand"
        v6() -> "V6 均衡 / Balanced"
        v5() -> "V5 均衡 / Balanced"
        v4() -> "V4 均衡 / Balanced"
        v3() -> "V3 均衡 / Balanced"
        v2() -> "V2 均衡 / Balanced"
        precise() -> "高精度 / Precise"
        economy() -> "省电 / Economy"
        v1() -> "V1 Enhanced"
        legacy() -> "V1 Legacy"
        continuous() -> "持续 GPS / Continuous GPS"
        passive() -> "纯被动 / Passive only"
        else -> "自定义 / Custom"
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
        put("algorithmVersion", algorithmVersion)
        put("useGps", useGps)
        put("useNetwork", useNetwork)
        put("highAccuracyM", highAccuracyM)
        put("coarseAccuracyM", coarseAccuracyM)
        put("freshSeconds", freshSeconds)
        put("confirmationSeconds", confirmationSeconds)
        put("maxLandSpeedMps", maxLandSpeedMps)
        put("gapSeconds", gapSeconds)
        put("stableCount", stableCount)
        put("movementCount", movementCount)
        put("movementConfirmSeconds", movementConfirmSeconds)
        put("minSampleSeconds", minSampleSeconds)
        put("sampleDistanceM", sampleDistanceM)
        put("turnDegrees", turnDegrees)
        put("simplifyToleranceM", simplifyToleranceM)
        put("initialBackoffSeconds", initialBackoffSeconds)
        put("maxBackoffSeconds", maxBackoffSeconds)
        put("backoffMultiplier", backoffMultiplier)
        put("lowBatteryPercent", lowBatteryPercent)
        put("lowStationarySeconds", lowStationarySeconds)
        put("chargingStationarySeconds", chargingStationarySeconds)
        put("boostCharging", boostCharging)
        put("respectPowerSave", respectPowerSave)
        put("motionEvidenceSeconds", motionEvidenceSeconds)
        put("motionRecheckSeconds", motionRecheckSeconds)
        put("motionRecheckIntervalSeconds", motionRecheckIntervalSeconds)
        put("motionGpsVerificationSignals", motionGpsVerificationSignals)
        put("motionGpsVerificationMinSpacingSeconds", motionGpsVerificationMinSpacingSeconds)
        put("providerHistorySeconds", providerHistorySeconds)
        put("motionRecheckCooldownSeconds", motionRecheckCooldownSeconds)
        put("motionRecheckMaxProbes", motionRecheckMaxProbes)
        put("boundedGpsVerificationCooldownSeconds", boundedGpsVerificationCooldownSeconds)
        put("gpsConsistencyWindowSeconds", gpsConsistencyWindowSeconds)
        put("slowConsistencySpeedMps", slowConsistencySpeedMps)
        put("fastGpsBackoffSeconds", fastGpsBackoffSeconds)
        put("fastGpsProbeSeconds", fastGpsProbeSeconds)
        put("fastGpsMinRunSeconds", fastGpsMinRunSeconds)
        put("chargingFastSeconds", chargingFastSeconds)
        put("chargingIntervalSeconds", chargingIntervalSeconds)
        put("fastEvidenceSeconds", fastEvidenceSeconds)
        put("movingGpsMinRunSeconds", movingGpsMinRunSeconds)
        put("preferHighAccuracyMoving", preferHighAccuracyMoving)
        put("passiveIntervalSeconds", passiveIntervalSeconds)
        put("useStepCounter", useStepCounter)
        put("stepBatchSeconds", stepBatchSeconds)
        put("stepEpisodeIdleSeconds", stepEpisodeIdleSeconds)
        put("stepEpisodeMinSteps", stepEpisodeMinSteps)
        put("discoveryWindowSeconds", discoveryWindowSeconds)
        put("discoveryGpsCooldownSeconds", discoveryGpsCooldownSeconds)
        put("discoveryDisplacementM", discoveryDisplacementM)
        put("useGnssStatus", useGnssStatus)
        put("gnssStatusIntervalSeconds", gnssStatusIntervalSeconds)
        put("enforcePassiveInterval", enforcePassiveInterval)
        put("stepGpsFailureThreshold", stepGpsFailureThreshold)
        put("stepGpsMaxCooldownSeconds", stepGpsMaxCooldownSeconds)
        put("routeSpacingM", routeSpacingM)
        put("routeMaxSeconds", routeMaxSeconds)
        put("stopBoundarySeconds", stopBoundarySeconds)
        put("stopConfirmSeconds", stopConfirmSeconds)
        put("v7StationaryCheckSeconds", v7StationaryCheckSeconds)
        put("v7MaxUncertaintyM", v7MaxUncertaintyM)
        put("v7GlobalBackoffSeconds", v7GlobalBackoffSeconds)
        put("v7GlobalMaxBackoffSeconds", v7GlobalMaxBackoffSeconds)
        put("v7PassiveGraceSeconds", v7PassiveGraceSeconds)
        put("v7GpsBudgetSecondsPerHour", v7GpsBudgetSecondsPerHour)
        put("v7ChargingGpsBudgetSecondsPerHour", v7ChargingGpsBudgetSecondsPerHour)
        put("v7RuntimeGapSeconds", v7RuntimeGapSeconds)
    }
    companion object {
        fun v8() = ExperimentConfig(algorithmVersion = 8, intervalSeconds = 2, routeSpacingM = 50, v7GpsBudgetSecondsPerHour = 450)
        fun v6() = ExperimentConfig(algorithmVersion = 6)
        fun v5() = ExperimentConfig(algorithmVersion = 5)
        fun v4() = ExperimentConfig(algorithmVersion = 4, movingSeconds = 30)
        fun v3() = v4().copy(algorithmVersion = 3)
        fun v2() = v4().copy(algorithmVersion = 2)
        fun v1() = ExperimentConfig(algorithmVersion = 1, movingSeconds = 20, anchorRadiusM = 35)
        fun legacy() = v1().copy(useModernRequests = false, preferFused = false,
            wakeCheckSeconds = 0, fastSeconds = 20)
        fun precise() = ExperimentConfig(routeSpacingM = 25, routeMaxSeconds = 20, v7MaxUncertaintyM = 40, v7GpsBudgetSecondsPerHour = 600, intervalSeconds = 3)
        fun economy() = ExperimentConfig(routeSpacingM = 100, routeMaxSeconds = 60, v7MaxUncertaintyM = 120, v7GpsBudgetSecondsPerHour = 180, v7StationaryCheckSeconds = 600)

        fun continuous() = ExperimentConfig(mode = Mode.CONTINUOUS_GPS, usePassive = false,
            useMotionSensor = false, preferFused = false, intervalSeconds = 5, wakeCheckSeconds = 0)
        fun passive() = ExperimentConfig(mode = Mode.PASSIVE_ONLY, useMotionSensor = false, wakeCheckSeconds = 0)
        fun parse(obj: JSONObject): ExperimentConfig {
            val defaults = when {
                obj.length()==0 -> v8()
                obj.length() > 0 && !obj.has("algorithmVersion") -> v1()
                obj.optInt("algorithmVersion",7) == 1 -> v1()
                obj.optInt("algorithmVersion",7) == 2 -> v2()
                obj.optInt("algorithmVersion",7) == 3 -> v3()
                obj.optInt("algorithmVersion",7) == 4 -> v4()
                obj.optInt("algorithmVersion",7) == 5 -> v5()
                obj.optInt("algorithmVersion",7) == 6 -> v6()
                obj.optInt("algorithmVersion",7) == 8 -> v8()
                else -> ExperimentConfig()
            }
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
                obj.optInt("fastSpeedMps", defaults.fastSpeedMps),
                algorithmVersion = obj.optInt("algorithmVersion", defaults.algorithmVersion),
                useGps = obj.optBoolean("useGps", defaults.useGps),
                useNetwork = obj.optBoolean("useNetwork", defaults.useNetwork),
                highAccuracyM = obj.optInt("highAccuracyM", minOf(defaults.highAccuracyM,obj.optInt("accuracyM",defaults.accuracyM))),
                coarseAccuracyM = obj.optInt("coarseAccuracyM", defaults.coarseAccuracyM),
                freshSeconds = obj.optInt("freshSeconds", defaults.freshSeconds),
                confirmationSeconds = obj.optInt("confirmationSeconds", defaults.confirmationSeconds),
                maxLandSpeedMps = obj.optInt("maxLandSpeedMps", defaults.maxLandSpeedMps),
                gapSeconds = obj.optInt("gapSeconds", defaults.gapSeconds),
                stableCount = obj.optInt("stableCount", defaults.stableCount),
                movementCount = obj.optInt("movementCount", defaults.movementCount),
                movementConfirmSeconds = obj.optInt("movementConfirmSeconds", defaults.movementConfirmSeconds),
                minSampleSeconds = obj.optInt("minSampleSeconds", defaults.minSampleSeconds),
                sampleDistanceM = obj.optInt("sampleDistanceM", defaults.sampleDistanceM),
                turnDegrees = obj.optInt("turnDegrees", defaults.turnDegrees),
                simplifyToleranceM = obj.optInt("simplifyToleranceM", defaults.simplifyToleranceM),
                initialBackoffSeconds = obj.optInt("initialBackoffSeconds", defaults.initialBackoffSeconds),
                maxBackoffSeconds = obj.optInt("maxBackoffSeconds", defaults.maxBackoffSeconds),
                backoffMultiplier = obj.optInt("backoffMultiplier", defaults.backoffMultiplier),
                lowBatteryPercent = obj.optInt("lowBatteryPercent", defaults.lowBatteryPercent),
                lowStationarySeconds = obj.optInt("lowStationarySeconds", defaults.lowStationarySeconds),
                chargingStationarySeconds = obj.optInt("chargingStationarySeconds", defaults.chargingStationarySeconds),
                boostCharging = obj.optBoolean("boostCharging", defaults.boostCharging),
                respectPowerSave = obj.optBoolean("respectPowerSave", defaults.respectPowerSave),
                motionEvidenceSeconds = obj.optInt("motionEvidenceSeconds", defaults.motionEvidenceSeconds),
                motionRecheckSeconds = obj.optInt("motionRecheckSeconds", defaults.motionRecheckSeconds),
                motionRecheckIntervalSeconds = obj.optInt("motionRecheckIntervalSeconds", defaults.motionRecheckIntervalSeconds),
                motionGpsVerificationSignals = obj.optInt("motionGpsVerificationSignals", defaults.motionGpsVerificationSignals),
                motionGpsVerificationMinSpacingSeconds = obj.optInt("motionGpsVerificationMinSpacingSeconds", defaults.motionGpsVerificationMinSpacingSeconds),
                providerHistorySeconds = obj.optInt("providerHistorySeconds", defaults.providerHistorySeconds),
                motionRecheckCooldownSeconds = obj.optInt("motionRecheckCooldownSeconds", defaults.motionRecheckCooldownSeconds),
                motionRecheckMaxProbes = obj.optInt("motionRecheckMaxProbes", defaults.motionRecheckMaxProbes),
                boundedGpsVerificationCooldownSeconds = obj.optInt("boundedGpsVerificationCooldownSeconds", defaults.boundedGpsVerificationCooldownSeconds),
                gpsConsistencyWindowSeconds = obj.optInt("gpsConsistencyWindowSeconds", defaults.gpsConsistencyWindowSeconds),
                slowConsistencySpeedMps = obj.optInt("slowConsistencySpeedMps", defaults.slowConsistencySpeedMps),
                fastGpsBackoffSeconds = obj.optInt("fastGpsBackoffSeconds", defaults.fastGpsBackoffSeconds),
                fastGpsProbeSeconds = obj.optInt("fastGpsProbeSeconds", defaults.fastGpsProbeSeconds),
                fastGpsMinRunSeconds = obj.optInt("fastGpsMinRunSeconds", defaults.fastGpsMinRunSeconds),
                chargingFastSeconds = obj.optInt("chargingFastSeconds", defaults.chargingFastSeconds),
                chargingIntervalSeconds = obj.optInt("chargingIntervalSeconds", defaults.chargingIntervalSeconds),
                fastEvidenceSeconds = obj.optInt("fastEvidenceSeconds", defaults.fastEvidenceSeconds),
                movingGpsMinRunSeconds = obj.optInt("movingGpsMinRunSeconds", defaults.movingGpsMinRunSeconds),
                preferHighAccuracyMoving = obj.optBoolean("preferHighAccuracyMoving", defaults.preferHighAccuracyMoving),
                passiveIntervalSeconds = obj.optInt("passiveIntervalSeconds", defaults.passiveIntervalSeconds),
                useStepCounter = obj.optBoolean("useStepCounter", defaults.useStepCounter),
                stepBatchSeconds = obj.optInt("stepBatchSeconds", defaults.stepBatchSeconds),
                stepEpisodeIdleSeconds = obj.optInt("stepEpisodeIdleSeconds", defaults.stepEpisodeIdleSeconds),
                stepEpisodeMinSteps = obj.optInt("stepEpisodeMinSteps", defaults.stepEpisodeMinSteps),
                discoveryWindowSeconds = obj.optInt("discoveryWindowSeconds", defaults.discoveryWindowSeconds),
                discoveryGpsCooldownSeconds = obj.optInt("discoveryGpsCooldownSeconds", defaults.discoveryGpsCooldownSeconds),
                discoveryDisplacementM = obj.optInt("discoveryDisplacementM", defaults.discoveryDisplacementM),
                useGnssStatus = obj.optBoolean("useGnssStatus", defaults.useGnssStatus),
                gnssStatusIntervalSeconds = obj.optInt("gnssStatusIntervalSeconds", defaults.gnssStatusIntervalSeconds),
                enforcePassiveInterval = obj.optBoolean("enforcePassiveInterval", defaults.enforcePassiveInterval),
                stepGpsFailureThreshold = obj.optInt("stepGpsFailureThreshold", defaults.stepGpsFailureThreshold),
                stepGpsMaxCooldownSeconds = obj.optInt("stepGpsMaxCooldownSeconds", defaults.stepGpsMaxCooldownSeconds),
                routeSpacingM = obj.optInt("routeSpacingM", defaults.routeSpacingM),
                routeMaxSeconds = obj.optInt("routeMaxSeconds", defaults.routeMaxSeconds),
                stopBoundarySeconds = obj.optInt("stopBoundarySeconds", defaults.stopBoundarySeconds),
                stopConfirmSeconds = obj.optInt("stopConfirmSeconds", defaults.stopConfirmSeconds),
                v7StationaryCheckSeconds = obj.optInt("v7StationaryCheckSeconds", defaults.v7StationaryCheckSeconds),
                v7MaxUncertaintyM = obj.optInt("v7MaxUncertaintyM", defaults.v7MaxUncertaintyM),
                v7GlobalBackoffSeconds = obj.optInt("v7GlobalBackoffSeconds", defaults.v7GlobalBackoffSeconds),
                v7GlobalMaxBackoffSeconds = obj.optInt("v7GlobalMaxBackoffSeconds", defaults.v7GlobalMaxBackoffSeconds),
                v7PassiveGraceSeconds = obj.optInt("v7PassiveGraceSeconds", defaults.v7PassiveGraceSeconds),
                v7GpsBudgetSecondsPerHour = obj.optInt("v7GpsBudgetSecondsPerHour", defaults.v7GpsBudgetSecondsPerHour),
                v7ChargingGpsBudgetSecondsPerHour = obj.optInt("v7ChargingGpsBudgetSecondsPerHour", defaults.v7ChargingGpsBudgetSecondsPerHour),
                v7RuntimeGapSeconds = obj.optInt("v7RuntimeGapSeconds", defaults.v7RuntimeGapSeconds)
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
