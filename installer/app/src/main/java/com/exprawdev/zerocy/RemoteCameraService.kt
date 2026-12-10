
package com.exprawdev.zerocy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class RemoteCameraService : Service() {

    companion object {
        const val ACTION_START = "com.exprawdev.zerocy.REMOTE_CAMERA_START"
        const val ACTION_STOP = "com.exprawdev.zerocy.REMOTE_CAMERA_STOP"

        private const val CHANNEL_ID = "zerocy_remote_camera"
        private const val NOTIFICATION_ID = 2002

        fun start(service: android.content.Context) {
            val intent = Intent(service, RemoteCameraService::class.java)
                .setAction(ACTION_START)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                service.startForegroundService(intent)
            } else {
                service.startService(intent)
            }
        }

        fun stop(service: android.content.Context) {
            val intent = Intent(service, RemoteCameraService::class.java)
                .setAction(ACTION_STOP)

            service.startService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_START -> startCameraForeground()
            ACTION_STOP -> stopCameraService()
            else -> stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startCameraForeground() {
        if (!hasCameraPermission()) {
            stopSelf()
            return
        }

        val notification = createNotification()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                var serviceType =
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA

                if (hasMicrophonePermission()) {
                    serviceType =
                        serviceType or
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                }

                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    serviceType
                )
            } else {
                startForeground(
                    NOTIFICATION_ID,
                    notification
                )
            }
        } catch (_: Exception) {
            stopSelf()
        }
    }

    private fun hasCameraPermission(): Boolean {
        return checkSelfPermission(
            android.Manifest.permission.CAMERA
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun hasMicrophonePermission(): Boolean {
        return checkSelfPermission(
            android.Manifest.permission.RECORD_AUDIO
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Zerocy Remote Camera",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when Remote Camera service is active."
            }

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val openAppIntent = Intent(
            this,
            MainActivity::class.java
        )

        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Zerocy Remote Camera")
            .setContentText("Remote Camera service is active.")
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun stopCameraService() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
