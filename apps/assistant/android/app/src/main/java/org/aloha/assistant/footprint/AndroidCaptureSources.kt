package org.aloha.assistant.footprint

import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.GnssStatus
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import java.util.concurrent.Executor

internal class AndroidPositionSource(
    private val manager: LocationManager, private val handler: Handler,
    private val config: ExperimentConfig,
    private val onFix: (Observation, Boolean) -> Unit,
    private val onChange: () -> Unit,
    private val onGnss: (GnssObservation) -> Unit = {}
) : PositionSource {
    override val id = "android-location"
    private val executor = Executor { handler.post(it) }
    private var activeListener: LocationListener? = null
    private val passiveListener = listener(true)
    private fun listener(passive: Boolean) = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!passive && activeListener !== this) return
            if (!location.hasAccuracy() && config.algorithmVersion<5) return
            onFix(Observation(id, location.provider ?: "unknown", "WGS84",
                location.latitude, location.longitude, if(location.hasAccuracy()) location.accuracy else Float.NaN,
                location.time, location.elapsedRealtimeNanos, location.isFromMockProvider,
                location.altitude.takeIf { location.hasAltitude() && it.isFinite() },
                location.speed.toDouble().takeIf { location.hasSpeed() && it.isFinite() },
                location.bearing.toDouble().takeIf { location.hasBearing() && it.isFinite() },
                if(Build.VERSION.SDK_INT>=26 && location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond.toDouble().takeIf { it.isFinite() } else null,
                if(Build.VERSION.SDK_INT>=26 && location.hasBearingAccuracy()) location.bearingAccuracyDegrees.toDouble().takeIf { it.isFinite() } else null,
                if(Build.VERSION.SDK_INT>=26 && location.hasVerticalAccuracy()) location.verticalAccuracyMeters.toDouble().takeIf { it.isFinite() } else null,
                if(Build.VERSION.SDK_INT>=29 && location.hasElapsedRealtimeUncertaintyNanos()) location.elapsedRealtimeUncertaintyNanos.takeIf { it.isFinite() } else null), passive)
        }
        override fun onProviderDisabled(provider: String) = onChange()
        override fun onProviderEnabled(provider: String) = onChange()
        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { }
    }
    override fun available(): Set<SamplingPolicy.Request> {
        val providers = manager.getProviders(true)
        return SamplingPolicy.Request.entries.filter { it != SamplingPolicy.Request.PASSIVE && provider(it) in providers &&
            (it != SamplingPolicy.Request.GPS || config.useGps) && (it != SamplingPolicy.Request.NETWORK || config.useNetwork) }.toSet()
    }
    private fun provider(request: SamplingPolicy.Request) = when (request) {
        SamplingPolicy.Request.GPS -> LocationManager.GPS_PROVIDER
        SamplingPolicy.Request.NETWORK -> LocationManager.NETWORK_PROVIDER
        SamplingPolicy.Request.FUSED -> "fused"
        SamplingPolicy.Request.PASSIVE -> LocationManager.PASSIVE_PROVIDER
    }
    override fun startPassive() {
        if (!config.usePassive || LocationManager.PASSIVE_PROVIDER !in manager.allProviders) return
        if (Build.VERSION.SDK_INT >= 31 && config.useModernRequests) {
            val request = LocationRequest.Builder(LocationRequest.PASSIVE_INTERVAL)
                .setMinUpdateIntervalMillis(passiveMs()).build()
            manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, request, executor, passiveListener)
        } else manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, passiveMs(), 0f, passiveListener, handler.looper)
    }
    private fun passiveMs()=if(config.algorithmVersion>=5) config.passiveIntervalSeconds*1000L else 0L
    private var gnssCallback:GnssStatus.Callback?=null
    private fun monitorGnss() {
        val callback=object:GnssStatus.Callback() {
            private var last:Long?=null
            override fun onFirstFix(ttffMillis:Int) {
                if(gnssCallback===this) onGnss(GnssObservation("first_fix",SystemClock.elapsedRealtimeNanos(),firstFixMs=ttffMillis))
            }
            override fun onSatelliteStatusChanged(status:GnssStatus) {
                if(gnssCallback!==this) return
                val now=SystemClock.elapsedRealtimeNanos()
                if(last?.let { now-it<config.gnssStatusIntervalSeconds*1_000_000_000L }==true) return
                last=now
                val count=status.satelliteCount
                val used=(0 until count).count { status.usedInFix(it) }
                val cn=(0 until count).map { status.getCn0DbHz(it).toDouble() }.filter { it.isFinite() }
                onGnss(GnssObservation("status",now,count,used,cn.takeIf { it.isNotEmpty() }?.average()))
            }
        }
        gnssCallback=callback
        if(!runCatching { manager.registerGnssStatusCallback(callback,handler) }.getOrDefault(false)) {
            gnssCallback=null
            handler.post { if(activeListener!=null) onGnss(GnssObservation("unavailable",SystemClock.elapsedRealtimeNanos())) }
        }
    }
    override fun startActive(request: SamplingPolicy.Request, intervalMs: Long, durationMs: Long?) {
        stopActive()
        val listener = listener(false)
        activeListener = listener
        if (Build.VERSION.SDK_INT >= 31 && config.useModernRequests) {
            val builder = LocationRequest.Builder(intervalMs)
                .setMinUpdateIntervalMillis(intervalMs)
                .setQuality(if (request == SamplingPolicy.Request.GPS) LocationRequest.QUALITY_HIGH_ACCURACY
                    else LocationRequest.QUALITY_BALANCED_POWER_ACCURACY)
            if (durationMs != null) builder.setDurationMillis(durationMs)
            manager.requestLocationUpdates(provider(request), builder.build(), executor, listener)
        } else manager.requestLocationUpdates(provider(request), intervalMs, 0f, listener, handler.looper)
        if(config.algorithmVersion>=5 && config.useGnssStatus && request==SamplingPolicy.Request.GPS) monitorGnss()
    }
    override fun stopActive() {
        gnssCallback?.let { runCatching { manager.unregisterGnssStatusCallback(it) } };gnssCallback=null
        activeListener?.let { manager.removeUpdates(it) }
        activeListener = null
    }
    override fun close() {
        try { stopActive() } finally { manager.removeUpdates(passiveListener) }
    }
}

internal class AndroidMotionSource(
    private val sensors: SensorManager, private val handler: Handler,
    private val onMotion: (Long) -> Unit
) : MotionSource {
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION)
    private var closed = false
    override var armed = false
        private set
    private val trigger = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            handler.post {
                armed = false
                if (!closed) {
                    onMotion(event.timestamp)
                    arm()
                }
            }
        }
    }
    override fun arm() {
        if (!closed && !armed && sensor != null) armed = sensors.requestTriggerSensor(trigger, sensor)
    }
    override fun close() {
        closed = true
        if (sensor != null) sensors.cancelTriggerSensor(trigger, sensor)
        armed = false
    }
}


/** Hardware cumulative step counter only, no continuous accelerometer polling. */
internal class AndroidStepSource(private val sensors:SensorManager, private val handler:Handler,
    private val config:ExperimentConfig, private val onStep:(StepObservation)->Unit):AutoCloseable {
    private val sensor=sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    val available get()=sensor!=null
    private var registered=false
    private val listener=object:SensorEventListener {
        override fun onSensorChanged(event:SensorEvent) {
            val count=event.values.firstOrNull() ?: return
            if(registered && count.isFinite() && count>=0f) onStep(StepObservation(event.timestamp,count.toLong(),event.sensor.name))
        }
        override fun onAccuracyChanged(sensor:Sensor?,accuracy:Int) {}
    }
    fun start():Boolean {
        val source=sensor ?: return false
        registered=runCatching { sensors.registerListener(listener,source,SensorManager.SENSOR_DELAY_NORMAL,
            config.stepBatchSeconds*1_000_000,handler) }.getOrDefault(false)
        return registered
    }
    override fun close() { registered=false;sensors.unregisterListener(listener) }
}
