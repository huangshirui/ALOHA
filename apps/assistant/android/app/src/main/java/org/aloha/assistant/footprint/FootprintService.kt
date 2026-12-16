package org.aloha.assistant.footprint

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Bundle
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import org.aloha.assistant.MainActivity
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

/** Initial baseline: explicit start, passive observations + bounded GPS requests. */
class FootprintService : Service(), LocationListener {
    private lateinit var manager: LocationManager
    private lateinit var worker: HandlerThread
    private lateinit var store: FootprintStore
    @Volatile private var collecting = false
    private val recent = LinkedHashSet<String>()

    override fun onCreate() {
        super.onCreate()
        manager = requireNotNull(getSystemService(LocationManager::class.java))
        worker = HandlerThread("footprint-writer").apply { start() }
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
            val providers = manager.getProviders(true)
            val active = when {
                LocationManager.GPS_PROVIDER in providers -> LocationManager.GPS_PROVIDER
                LocationManager.NETWORK_PROVIDER in providers -> LocationManager.NETWORK_PROVIDER
                else -> null
            }
            if (active == null) {
                error("No enabled provider")
            }
            collecting = true
            state = "collecting"
            if (LocationManager.PASSIVE_PROVIDER in providers) {
                manager.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 0L, 0f, this, worker.looper)
            }
            manager.requestLocationUpdates(active, 30_000L, 25f, this, worker.looper)
        } catch (_: Exception) {
            collecting = false
            state = "start_failed"
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onLocationChanged(location: Location) {
        if (!collecting || !location.hasAccuracy()) return
        if (!FixQuality.accepts(location.latitude, location.longitude, location.accuracy,
                SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos)) return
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
            if (collecting) store.append(id, raw.toString())
        } catch (_: Exception) {
            // Fail closed; never log a location or silently continue losing data.
            collecting = false
            state = "storage_failed"
            stopSelf()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (provider != LocationManager.PASSIVE_PROVIDER && collecting) {
            collecting = false
            state = "provider_disabled"
            stopSelf()
        }
    }
    override fun onProviderEnabled(provider: String) { }
    @Suppress("DEPRECATION")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { }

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
        runCatching { manager.removeUpdates(this) }
        Handler(worker.looper).post { store.close() }
        worker.quitSafely()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (state == "collecting") state = "stopped"
        super.onDestroy()
    }

    companion object {
        private const val STOP = "org.aloha.assistant.STOP_FOOTPRINT"
        @Volatile var state: String = "stopped"
            private set
    }
}
