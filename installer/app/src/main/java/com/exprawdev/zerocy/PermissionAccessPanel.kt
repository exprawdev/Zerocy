
package com.exprawdev.zerocy

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PermissionAccessPanel() {
    val context = LocalContext.current

    var refresh by remember { mutableIntStateOf(0) }

    val cameraGranted = remember(refresh) {
        context.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    val microphoneGranted = remember(refresh) {
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    val usageAccessGranted = remember(refresh) {
        isZerocyUsageAccessGranted(context)
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            refresh++
        }

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp)
        ) {
            Text(
                text = "Feature Permissions",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text("Remote Camera: ${permissionStatus(cameraGranted)}")
            Text("Sound Around: ${permissionStatus(microphoneGranted)}")
            Text("Typed Texts access: ${permissionStatus(usageAccessGranted)}")

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Live Screen",
                style = MaterialTheme.typography.titleMedium
            )

            Text(
                text = "Android will request screen-capture consent when a Live Screen session starts. This is separate from media-library permissions."
            )

            Spacer(modifier = Modifier.height(14.dp))

            OutlinedButton(
                onClick = {
                    permissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.CAMERA,
                            Manifest.permission.RECORD_AUDIO
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Request Camera & Microphone")
            }

            OutlinedButton(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        )
                    } catch (_: Exception) {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse(
                                    "package:${context.packageName}"
                                )
                            )
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Usage Access Settings")
            }

            OutlinedButton(
                onClick = {
                    refresh++
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Refresh Permission Status")
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "No broad photo, video, or audio library access is requested by this panel.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun permissionStatus(granted: Boolean): String {
    return if (granted) "Granted" else "Not granted"
}

private fun isZerocyUsageAccessGranted(
    context: Context
): Boolean {
    val appOps =
        context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager

    @Suppress("DEPRECATION")
    val mode = appOps.checkOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName
    )

    return mode == AppOpsManager.MODE_ALLOWED
}
