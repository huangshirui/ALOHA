package org.aloha.assistant.footprint

import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import java.util.concurrent.Executor

internal class AndroidPositionSource(
    private val manager: LocationManager, private val handler: Handler,
    private val config: ExperimentConfig,
    private val onFix: (Observation, Boolean) -> Unit,
    private val onChange: () -> Unit
) : PositionSource {
    override val id = "android-location"
    private val executor = Executor { handler.post(it) }
    private var activeListener: LocationListener? = null
    private val passiveListener = listener(true)
    private fun listener(passive: Boolean) = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!passive && activeListener !== this) return
            if (!location.hasAccuracy()) return
            onFix(Observation(id, location.provider ?: "unknown", "WGS84",
                location.latitude, location.longitude, location.accuracy,
                location.time, location.elapsedRealtimeNanos, location.isFromMockProvider,
                location.altitude.takeIf { location.hasAltitude() && it.isFinite() },
                location.speed.toDouble().takeIf { location.hasSpeed() && it.isFinite() },
                location.bearing.toDouble().takeIf { location.hasBearing() && it.isFinite() }), passive)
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
                .setMinUpdateIntervalMillis(0).build()
            manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, request, executor, passiveListener)
        } else manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, passiveListener, handler.looper)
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
    }
    override fun stopActive() {
        activeListener?.let { manager.removeUpdates(it) }
        activeListener = null
    }
    override fun close() {
        try { stopActive() } finally { manager.removeUpdates(passiveListener) }
    }
}

internal class AndroidMotionSource(
    private val sensors: SensorManager, private val handler: Handler,
    private val onMotion: () -> Unit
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
                    onMotion()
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
