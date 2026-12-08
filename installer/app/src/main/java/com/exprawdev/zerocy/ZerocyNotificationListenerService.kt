
package com.exprawdev.zerocy

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

class ZerocyNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i("ZerocyNotification", "Notification access connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.i("ZerocyNotification", "Notification access disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        // Notification content is not collected or transmitted.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        // Notification content is not collected or transmitted.
    }
}
