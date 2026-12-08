
package com.exprawdev.zerocy

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
fun PermissionAccessPanel() {
    val context = LocalContext.current
    val activity = context as? Activity

    var refresh by remember { mutableIntStateOf(0) }

    val cameraGranted = remember(refresh) {
        context.checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
    }

    val microphoneGranted = remember(refresh) {
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    val notificationAccess = remember(refresh) {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        )

        !TextUtils.isEmpty(enabled) &&
            enabled.contains(context.packageName)
    }

    val mediaPermissions = remember {
        when {
            Build.VERSION.SDK_INT >= 34 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )

            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO
            )

            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
    }

    val mediaGranted = remember(refresh) {
        mediaPermissions.all {
            context.checkSelfPermission(it) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(18.dp)
        ) {
            Text(
                text = "Additional Permissions",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text("Camera: ${if (cameraGranted) "Granted" else "Not granted"}")
            Text("Microphone: ${if (microphoneGranted) "Granted" else "Not granted"}")
            Text("Media Read: ${if (mediaGranted) "Granted" else "Not fully granted"}")
            Text("Notification Access: ${if (notificationAccess) "Enabled" else "Not enabled"}")

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedButton(
                onClick = {
                    activity?.requestPermissions(
                        arrayOf(
                            Manifest.permission.CAMERA,
                            Manifest.permission.RECORD_AUDIO
                        ),
                        501
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Request Camera & Microphone")
            }

            OutlinedButton(
                onClick = {
                    activity?.requestPermissions(
                        mediaPermissions,
                        502
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Request Read Media Access")
            }

            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Open Notification Access Settings")
            }

            OutlinedButton(
                onClick = {
                    refresh++
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Refresh Permission Status")
            }
        }
    }
}
