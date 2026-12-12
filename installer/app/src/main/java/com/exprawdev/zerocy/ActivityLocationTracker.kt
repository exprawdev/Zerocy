
package com.exprawdev.zerocy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.BatteryManager
import android.os.Looper
import android.util.Log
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
import java.util.concurrent.atomic.AtomicBoolean

class ActivityLocationTracker(context: Context) {

    companion object {
        private const val TAG = "ZerocyLocation"
    }

    private val appContext = context.applicationContext

    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val telemetryInFlight = AtomicBoolean(false)

    private var callback: LocationCallback? = null
    @Volatile private var running = false

    fun start() {
        if (running) {
            Log.d(TAG, "Tracker already running")
            return
        }

        if (!hasLocationPermission()) {
            Log.e(TAG, "Location permission is missing")
            return
        }

        val request = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            5000L
        )
            .setMinUpdateIntervalMillis(3000L)
            .setMinUpdateDistanceMeters(0f)
            .build()

        val locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation

                if (location == null) {
                    Log.w(TAG, "Location callback returned null")
                    return
                }

                Log.i(
                    TAG,
                    "GPS received: ${location.latitude}, ${location.longitude}, accuracy=${location.accuracy}"
                )

                sendTelemetry(location)
            }
        }

        callback = locationCallback

        try {
            fusedClient.requestLocationUpdates(
                request,
                locationCallback,
                Looper.getMainLooper()
            )
                .addOnSuccessListener {
                    running = true
                    Log.i(TAG, "Location updates successfully registered")

                    fusedClient.lastLocation
                        .addOnSuccessListener { location ->
                            if (location != null) {
                                Log.i(TAG, "Sending last known location")
                                sendTelemetry(location)
                            } else {
                                Log.w(TAG, "No last known location available yet")
                            }
                        }
                        .addOnFailureListener { error ->
                            Log.e(TAG, "Unable to get last known location", error)
                        }
                }
                .addOnFailureListener { error ->
                    running = false
                    callback = null
                    Log.e(TAG, "Unable to register location updates", error)
                }

        } catch (error: SecurityException) {
            callback = null
            running = false
            Log.e(TAG, "Location permission was revoked", error)
        } catch (error: Exception) {
            callback = null
            running = false
            Log.e(TAG, "Unexpected GPS startup error", error)
        }
    }

    fun stop() {
        callback?.let { activeCallback ->
            try {
                fusedClient.removeLocationUpdates(activeCallback)
                    .addOnFailureListener { error ->
                        Log.e(TAG, "Unable to remove location updates", error)
                    }
            } catch (error: Exception) {
                Log.e(TAG, "Error stopping location updates", error)
            }
        }

        callback = null
        running = false

        Log.i(TAG, "Location tracker stopped")
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarse = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fine || coarse
    }

    private fun sendTelemetry(location: Location) {
        if (!hasLocationPermission()) {
            Log.e(TAG, "Permission missing before telemetry")
            return
        }

        if (!telemetryInFlight.compareAndSet(false, true)) {
            Log.d(TAG, "Telemetry already in progress")
            return
        }

        scope.launch {
            try {
                val batteryManager =
                    appContext.getSystemService(
                        Context.BATTERY_SERVICE
                    ) as BatteryManager

                val battery = batteryManager.getIntProperty(
                    BatteryManager.BATTERY_PROPERTY_CAPACITY
                ).coerceIn(0, 100)

                val sent = PairingApi.sendTelemetry(
                    context = appContext,
                    batteryLevel = battery,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracy = location.accuracy
                )

                if (sent) {
                    Log.i(TAG, "GPS telemetry successfully sent")
                } else {
                    Log.e(TAG, "GPS telemetry failed; check PairingApi logs")
                }

            } catch (error: Exception) {
                Log.e(TAG, "GPS telemetry exception", error)
            } finally {
                telemetryInFlight.set(false)
            }
        }
    }

    fun release() {
        stop()
        scope.cancel()
    }
}
