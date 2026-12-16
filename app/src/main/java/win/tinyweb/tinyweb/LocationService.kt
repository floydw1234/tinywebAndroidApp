package win.tinyweb.tinyweb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * "Always" sharing: a foreground service (visible notification, no
 * hidden background work) that asks LocationManager for significant
 * changes only — at least ~100 m or ~60 s apart at OS level, gated
 * again by the 100 m / 5 min publish policy before anything is sent.
 */
class LocationService : Service() {
    private val scope = CoroutineScope(Dispatchers.IO)
    private var locationManager: LocationManager? = null
    private var registered = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            scope.launch {
                LocationPublisher(this@LocationService).onFix(
                    location.latitude, location.longitude,
                    if (location.hasAccuracy()) location.accuracy.toDouble() else 0.0,
                    setOf(LocationModes.ALWAYS),
                )
            }
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val hasAlways = try {
            FamilyStore(this).loadAll().any { it.identity.enrolled && it.locationMode == LocationModes.ALWAYS }
        } catch (e: FamilyStoreOpenException) {
            // Unreadable store: refuse to run (and never decide "no family
            // wants always-sharing" from an assumed-empty list).
            android.util.Log.e("TinyWebLocation", "family store could not be opened; location service refused: ${e.cause?.message ?: e.message}", e)
            stopSelf(); return START_NOT_STICKY
        }
        if (!hasAlways) { stopSelf(); return START_NOT_STICKY }
        startForegroundWithNotification()
        register()
        return START_STICKY
    }

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Location sharing", NotificationManager.IMPORTANCE_LOW))
        val notification = Notification.Builder(this, CHANNEL)
            .setContentTitle("TinyWeb location sharing is on")
            .setContentText("Your family can see roughly where you are. Turn it off any time in Settings.")
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            @Suppress("DEPRECATION") startForeground(NOTIF_ID, notification)
        }
    }

    @Suppress("MissingPermission") // Callers start this only after the permission flow grants location.
    private fun register() {
        if (registered) return
        val lm = getSystemService(LocationManager::class.java); locationManager = lm
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.isProviderEnabled(provider)) {
                    lm.requestLocationUpdates(provider, MIN_TIME_MS, MIN_DISTANCE_M, listener, Looper.getMainLooper())
                    registered = true
                }
            } catch (e: Exception) { /* provider unavailable: the other one may still deliver */ }
        }
        lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { listener.onLocationChanged(it) }
    }

    override fun onDestroy() {
        try { locationManager?.removeUpdates(listener) } catch (e: Exception) { }
        registered = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "tinyweb_location"
        private const val NOTIF_ID = 42
        const val MIN_TIME_MS = 60_000L
        const val MIN_DISTANCE_M = 100f

        fun sync(context: Context) {
            val anyAlways = try {
                FamilyStore(context).loadAll().any { it.identity.enrolled && it.locationMode == LocationModes.ALWAYS }
            } catch (e: FamilyStoreOpenException) {
                // Unreadable store: leave the service state untouched
                // instead of starting/stopping it from an assumed list.
                android.util.Log.e("TinyWebLocation", "family store could not be opened; location sync refused: ${e.cause?.message ?: e.message}", e)
                return
            }
            val intent = Intent(context, LocationService::class.java)
            if (anyAlways) {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent) else context.startService(intent)
            } else {
                context.stopService(intent)
            }
        }
    }
}
