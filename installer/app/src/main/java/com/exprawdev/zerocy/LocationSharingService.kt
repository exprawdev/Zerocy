
package com.exprawdev.zerocy

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class LocationSharingService : Service() {

    companion object {
        const val ACTION_START =
            "com.exprawdev.zerocy.action.START_LOCATION"

        const val ACTION_STOP =
            "com.exprawdev.zerocy.action.STOP_LOCATION"

        private const val CHANNEL_ID = "zerocy_location_sharing"
        private const val NOTIFICATION_ID = 4101

        fun start(context: Context) {
            val intent = Intent(
                context,
                LocationSharingService::class.java
            ).apply {
                action = ACTION_START
            }

            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(
                context,
                LocationSharingService::class.java
            ).apply {
                action = ACTION_STOP
            }

            context.startService(intent)
        }
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient

    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var locationCallback: LocationCallback? = null

    override fun onCreate() {
        super.onCreate()

        fusedLocationClient =
            LocationServices.getFusedLocationProviderClient(this)

        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        when (intent?.action) {
            ACTION_STOP -> {
                stopLocationSharing()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                if (!hasLocationPermission()) {
                    stopLocationSharing()
                    return START_NOT_STICKY
                }

                startForegroundNotification()
                startLocationUpdates()
            }

            else -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        return START_NOT_STICKY
    }

    private fun hasLocationPermission(): Boolean {
        val fineLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarseLocation = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fineLocation || coarseLocation
    }

    private fun startForegroundNotification() {
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= 34) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(
            this,
            LocationSharingService::class.java
        ).apply {
            action = ACTION_STOP
        }

        val stopPendingIntent = PendingIntent.getService(
            this,
            4102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Zerocy location sharing")
            .setContentText(
                "Device location sharing is active."
            )
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop",
                stopPendingIntent
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Location sharing",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description =
                    "Shows when Zerocy is sharing device location."
            }

            val manager = getSystemService(
                NotificationManager::class.java
            )

            manager.createNotificationChannel(channel)
        }
    }

    private fun startLocationUpdates() {
        if (!hasLocationPermission()) {
            stopLocationSharing()
            return
        }

        val request = LocationRequest.Builder(
            Priority.PRIORITY_BALANCED_POWER_ACCURACY,
            60_000L
        )
            .setMinUpdateIntervalMillis(30_000L)
            .setMinUpdateDistanceMeters(20f)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(
                result: LocationResult
            ) {
                val location = result.lastLocation ?: return
                sendLocationTelemetry(location)
            }
        }

        locationCallback = callback

        try {
            fusedLocationClient.requestLocationUpdates(
                request,
                callback,
                Looper.getMainLooper()
            )
        } catch (_: SecurityException) {
            stopLocationSharing()
        }
    }

    private fun sendLocationTelemetry(location: Location) {
        val batteryManager = getSystemService(
            BATTERY_SERVICE
        ) as BatteryManager

        val batteryLevel = batteryManager.getIntProperty(
            BatteryManager.BATTERY_PROPERTY_CAPACITY
        ).coerceIn(0, 100)

        serviceScope.launch {
            PairingApi.sendTelemetry(
                context = this@LocationSharingService,
                batteryLevel = batteryLevel,
                latitude = location.latitude,
                longitude = location.longitude,
                accuracy = location.accuracy
            )
        }
    }

    private fun stopLocationSharing() {
        locationCallback?.let { callback ->
            fusedLocationClient.removeLocationUpdates(callback)
        }

        locationCallback = null

        getSharedPreferences(
            "zerocy_location",
            Context.MODE_PRIVATE
        ).edit()
            .putBoolean("sharing_active", false)
            .apply()

        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        locationCallback?.let { callback ->
            fusedLocationClient.removeLocationUpdates(callback)
        }

        locationCallback = null
        serviceScope.cancel()

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
