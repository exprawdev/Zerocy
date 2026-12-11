
package com.exprawdev.zerocy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.BatteryManager
import android.os.Looper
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

class ActivityLocationTracker(
    context: Context
) {

    private val appContext = context.applicationContext

    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)

    private val scope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val telemetryInFlight = AtomicBoolean(false)

    private var callback: LocationCallback? = null
    private var running = false

    fun start() {
        if (running || !hasLocationPermission()) return

        val request = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY,
            5_000L
        )
            .setMinUpdateIntervalMillis(3_000L)
            .setMinUpdateDistanceMeters(0f)
            .build()

        val locationCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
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

            running = true
        } catch (_: SecurityException) {
            callback = null
            running = false
        }
    }

    fun stop() {
        callback?.let { activeCallback ->
            fusedClient.removeLocationUpdates(activeCallback)
        }

        callback = null
        running = false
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
        if (!telemetryInFlight.compareAndSet(false, true)) {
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

                PairingApi.sendTelemetry(
                    context = appContext,
                    batteryLevel = battery,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    accuracy = location.accuracy
                )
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
