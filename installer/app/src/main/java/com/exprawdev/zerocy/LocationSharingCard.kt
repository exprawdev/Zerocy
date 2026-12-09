
package com.exprawdev.zerocy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner

@Composable
fun LocationSharingCard(
    pairingConnected: Boolean
) {
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner

    val preferences = remember {
        context.getSharedPreferences(
            "zerocy_location",
            Context.MODE_PRIVATE
        )
    }

    var sharingActive by remember {
        mutableStateOf(
            preferences.getBoolean("sharing_active", false)
        )
    }

    var statusMessage by remember {
        mutableStateOf(
            if (sharingActive) {
                "Location sharing is active."
            } else {
                "Location sharing is stopped."
            }
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val active = preferences.getBoolean(
                    "sharing_active",
                    false
                )

                sharingActive = active

                statusMessage = if (active) {
                    "Location sharing is active."
                } else {
                    "Location sharing is stopped."
                }
            }
        }

        lifecycleOwner?.lifecycle?.addObserver(observer)

        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->

            val fineGranted =
                results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_FINE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED

            val coarseGranted =
                results[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED

            val notificationGranted =
                Build.VERSION.SDK_INT < 33 ||
                results[Manifest.permission.POST_NOTIFICATIONS] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED

            if (!fineGranted && !coarseGranted) {
                statusMessage = "Location permission is required."
                return@rememberLauncherForActivityResult
            }

            if (!notificationGranted) {
                statusMessage = "Notification permission is required."
                return@rememberLauncherForActivityResult
            }

            try {
                LocationSharingService.start(context)

                sharingActive = true
                statusMessage = "Location sharing is active."

                preferences.edit()
                    .putBoolean("sharing_active", true)
                    .apply()

            } catch (e: Exception) {
                sharingActive = false
                statusMessage =
                    e.localizedMessage ?: "Unable to start location sharing."
            }
        }

    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                "Location Sharing",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                "Share this device location with your connected Zeropy Parent.",
                fontSize = 13.sp,
                color = Color.Gray
            )

            Text(
                if (sharingActive) "SHARING ACTIVE" else "SHARING STOPPED",
                fontWeight = FontWeight.Bold,
                color = if (sharingActive) {
                    Color(0xFF16834A)
                } else {
                    Color.Gray
                }
            )

            Text(
                statusMessage,
                fontSize = 12.sp,
                color = Color.DarkGray
            )

            Button(
                onClick = {
                    val permissions = mutableListOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )

                    if (Build.VERSION.SDK_INT >= 33) {
                        permissions.add(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }

                    permissionLauncher.launch(
                        permissions.toTypedArray()
                    )
                },
                enabled = pairingConnected && !sharingActive,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text("Start Location Sharing")
            }

            OutlinedButton(
                onClick = {
                    LocationSharingService.stop(context)

                    sharingActive = false
                    statusMessage = "Location sharing stopped."

                    preferences.edit()
                        .putBoolean("sharing_active", false)
                        .apply()
                },
                enabled = sharingActive,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(13.dp)
            ) {
                Text(
                    "Stop Location Sharing",
                    color = Color(0xFFCC4242)
                )
            }

            if (!pairingConnected) {
                Text(
                    "Connect this device to Zeropy Parent before sharing location.",
                    fontSize = 12.sp,
                    color = Color(0xFF9A6700)
                )
            }
        }
    }
}
