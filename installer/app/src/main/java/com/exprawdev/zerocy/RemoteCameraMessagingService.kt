
package com.exprawdev.zerocy

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

class RemoteCameraMessagingService : FirebaseMessagingService() {

    companion object {
        private const val CHANNEL_ID = "zerocy_remote_camera"
        private const val NOTIFICATION_ID = 7301
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)

        // Register the refreshed FCM token with the Zeropy API.
        Thread {
            try {
                RemoteCameraApi.registerFcmToken(
                    applicationContext,
                    token
                )
            } catch (e: Exception) {
                android.util.Log.e(
                    "ZerocyFCM",
                    "FCM token registration failed",
                    e
                )
            }
        }.start()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        val type = message.data["type"] ?: return

        if (type != "remote_camera_request") {
            return
        }

        val sessionId = message.data["session_id"] ?: return
        val deviceName = message.data["device_name"] ?: "Zerocy"

        showRemoteCameraNotification(
            sessionId = sessionId,
            deviceName = deviceName
        )
    }

    private fun showRemoteCameraNotification(
        sessionId: String,
        deviceName: String
    ) {
        createNotificationChannel()

        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP

            putExtra("remote_camera_session_id", sessionId)
            putExtra("remote_camera_request", true)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                    PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Remote Camera")
            .setContentText("$deviceName menerima permintaan kamera dari Zeropy.")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(
                        "Zeropy meminta akses Remote Camera. " +
                        "Ketuk notifikasi untuk membuka Zerocy."
                    )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val manager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Remote Camera Requests",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Notifications for Zeropy Remote Camera requests"
            }

            val manager =
                getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            manager.createNotificationChannel(channel)
        }
    }
}
