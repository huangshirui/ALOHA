package org.aloha.assistant.footprint

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.TriggerEvent
import android.hardware.TriggerEventListener
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import org.aloha.assistant.MainActivity
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

/** Experimental bounded active probes + passive reception. No wake lock, no
 * automatic restart. All policy, provider subscriptions and writes are serialized.
 */
class FootprintService : Service() {
    private lateinit var manager: LocationManager
    private lateinit var sensors: SensorManager
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler
    private lateinit var store: FootprintStore
    private lateinit var policy: SamplingPolicy
    @Volatile private var collecting = false
    private val recent = LinkedHashSet<String>()
    private var anchor: Location? = null
    private var active = SamplingPolicy.Request.PASSIVE
    private var activeSince = 0L
    private var activeMs = 0L
    private var started = 0L
    private var accepted = 0L
    private var rejected = 0L
    private var passiveOnly = 0L
    private var lastAccepted: Long? = null
    private var maxGapMs = 0L
    private var motionArmed = false
    private var lastActiveEnd = 0L

    private val passiveListener = listener(true)
    private val activeListener = listener(false)
    private fun listener(passive: Boolean) = object : LocationListener {
        override fun onLocationChanged(location: Location) = receive(location, passive)
        override fun onProviderDisabled(provider: String) { if (collecting) evaluate() }
        override fun onProviderEnabled(provider: String) { if (collecting) evaluate() }
        @Suppress("DEPRECATION")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { }
    }
    private val movementTrigger = object : TriggerEventListener() {
        override fun onTrigger(event: TriggerEvent) {
            handler.post {
                motionArmed = false
                if (collecting) {
                    policy.motionSignal(SystemClock.elapsedRealtime())
                    evaluate()
                    armMotion()
                }
            }
        }
    }
    private val ticker = object : Runnable {
        override fun run() {
            if (!collecting) return
            evaluate()
            if (collecting) handler.postDelayed(this, 5_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        manager = requireNotNull(getSystemService(LocationManager::class.java))
        sensors = requireNotNull(getSystemService(SensorManager::class.java))
        worker = HandlerThread("footprint-writer").apply { start() }
        handler = Handler(worker.looper)
        store = FootprintStore(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            collecting = false
            state = "stopped"
            stopSelf()
            return START_NOT_STICKY
        }
        if (collecting) return START_NOT_STICKY
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            state = "permission_required"
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(1, notification())
            collecting = true
            state = "collecting"
            handler.post {
                if (!collecting) return@post
                try {
                    started = SystemClock.elapsedRealtime()
                    policy = SamplingPolicy(started)
                    lastActiveEnd = started - 5_000
                    if (LocationManager.PASSIVE_PROVIDER in manager.allProviders) {
                        manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, passiveListener, worker.looper)
                    }
                    armMotion()
                    ticker.run()
                } catch (_: Exception) { fail("start_failed") }
            }
        } catch (_: Exception) { fail("start_failed") }
        return START_NOT_STICKY
    }

    private fun armMotion() {
        if (!collecting || motionArmed) return
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_SIGNIFICANT_MOTION) ?: return
        motionArmed = sensors.requestTriggerSensor(movementTrigger, sensor)
    }

    private fun evaluate() {
        if (!collecting) return
        try {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                fail("permission_required")
                return
            }
            val now = SystemClock.elapsedRealtime()
            val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val low = (level >= 0 && scale > 0 && level * 100 / scale <= 20) ||
                (getSystemService(PowerManager::class.java)?.isPowerSaveMode == true)
            val providers = manager.getProviders(true)
            val desired = policy.tick(now, charging, low,
                LocationManager.GPS_PROVIDER in providers, LocationManager.NETWORK_PROVIDER in providers)
            if (desired != active) {
                if (active != SamplingPolicy.Request.PASSIVE) {
                    manager.removeUpdates(activeListener)
                    activeMs += now - activeSince
                    lastActiveEnd = now
                }
                active = SamplingPolicy.Request.PASSIVE
                if (desired != SamplingPolicy.Request.PASSIVE && collecting) {
                    val provider = if (desired == SamplingPolicy.Request.GPS) LocationManager.GPS_PROVIDER
                        else LocationManager.NETWORK_PROVIDER
                    // Short probes; actual provider scheduling remains OS controlled.
                    manager.requestLocationUpdates(provider, if (charging) 2_000L else 5_000L, 0f, activeListener, worker.looper)
                    active = desired
                    activeSince = now
                }
            }
            publish(now)
        } catch (_: Exception) { fail("provider_failed") }
    }

    private fun receive(location: Location, passive: Boolean) {
        if (!collecting) return
        val now = SystemClock.elapsedRealtime()
        if (!location.hasAccuracy() || !FixQuality.accepts(location.latitude, location.longitude,
                location.accuracy, SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos)) {
            rejected++
            return
        }
        val key = "${location.provider}:${location.elapsedRealtimeNanos}"
        if (!recent.add(key)) return
        if (recent.size > 512) recent.remove(recent.first())
        try {
            val id = UUID.randomUUID().toString()
            val raw = JSONObject().apply {
                put("schemaVersion", 1)
                put("id", id)
                put("observedAtEpochMs", location.time)
                put("receivedAtEpochMs", System.currentTimeMillis())
                put("receivedZoneId", ZoneId.systemDefault().id)
                put("elapsedRealtimeNanos", location.elapsedRealtimeNanos)
                put("provider", location.provider ?: "unknown")
                put("coordinateSystem", "WGS84")
                put("latitude", location.latitude)
                put("longitude", location.longitude)
                put("accuracyM", location.accuracy.toDouble())
                put("isMock", location.isFromMockProvider)
                if (location.hasAltitude()) put("altitudeM", location.altitude)
                if (location.hasSpeed()) put("speedMps", location.speed.toDouble())
                if (location.hasBearing()) put("bearingDeg", location.bearing.toDouble())
            }
            if (!collecting) return
            store.append(id, raw.toString())
            accepted++
            lastAccepted?.let { maxGapMs = maxOf(maxGapMs, now - it) }
            lastAccepted = now
            val independent = passive && active == SamplingPolicy.Request.PASSIVE && now - lastActiveEnd >= 5_000
            if (independent) passiveOnly++
            // All quality-valid raw points are saved. Only recent, sufficiently
            // accurate non-mock points may drive the adaptive policy.
            if ((active != SamplingPolicy.Request.PASSIVE || independent) &&
                !location.isFromMockProvider && location.accuracy <= 50f &&
                SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos in 0L..10_000_000_000L) {
                val previous = anchor
                val excess = previous?.let {
                    (it.distanceTo(location) - maxOf(35f, it.accuracy + location.accuracy)).toDouble()
                }
                if (previous == null || (excess ?: 0.0) > 0) anchor = Location(location)
                policy.goodFix(now, excess, if (location.hasSpeed()) location.speed.toDouble() else null, independent)
            }
            evaluate()
        } catch (_: Exception) { fail("storage_failed") }
    }

    private fun publish(now: Long) {
        val total = (now - started).coerceAtLeast(1)
        val requested = activeMs + if (active != SamplingPolicy.Request.PASSIVE) now - activeSince else 0
        diagnostics = "Motion: ${policy.motion} / Request: $active\n" +
            "Session: ${total / 1000}s / active requested: ${requested / 1000}s (${requested * 100 / total}%)\n" +
            "Accepted: $accepted / passive-only: $passiveOnly / rejected: $rejected\n" +
            "Last fix age: ${lastAccepted?.let { (now-it)/1000 } ?: -1}s / max receive gap: ${maxGapMs/1000}s\n" +
            "Significant motion sensor: ${if (motionArmed) "armed" else "unavailable"}"
    }

    private fun fail(reason: String) {
        collecting = false
        state = reason
        stopSelf()
    }

    private fun notification(): Notification {
        val nm = requireNotNull(getSystemService(NotificationManager::class.java))
        nm.createNotificationChannel(NotificationChannel("footprint", "Footprint recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 1, Intent(this, FootprintService::class.java).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, "footprint")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("ALOHA Assistant · 足迹")
            .setContentText("正在本机记录位置 / Recording location locally")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "停止 / Stop", stop).build())
            .setOngoing(true).build()
    }

    override fun onDestroy() {
        collecting = false
        handler.removeCallbacks(ticker)
        handler.post {
            runCatching { manager.removeUpdates(activeListener) }
            runCatching { manager.removeUpdates(passiveListener) }
            runCatching { sensors.cancelTriggerSensor(movementTrigger, null) }
            if (::policy.isInitialized) publish(SystemClock.elapsedRealtime())
            store.close()
        }
        worker.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (state == "collecting") state = "stopped"
        super.onDestroy()
    }

    companion object {
        private const val STOP = "org.aloha.assistant.STOP_FOOTPRINT"
        @Volatile var state: String = "stopped"
            private set
        @Volatile var diagnostics: String = "No session"
            private set
    }
}
