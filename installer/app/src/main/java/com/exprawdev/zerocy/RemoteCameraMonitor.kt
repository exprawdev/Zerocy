
package com.exprawdev.zerocy

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

object RemoteCameraMonitor {

    private const val POLL_INTERVAL = 5000L

    private var monitorJob: Job? = null

    private val notifiedSessions = mutableSetOf<String>()

    @Synchronized
    fun start(
        context: Context,
        onRequestDetected: (JSONObject) -> Unit
    ) {
        if (monitorJob?.isActive == true) return

        val appContext = context.applicationContext

        val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Main
        )

        monitorJob = scope.launch {
            while (isActive) {
                try {
                    val requests =
                        RemoteCameraApi.getPendingRequests(appContext)

                    for (request in requests) {
                        val sessionId =
                            request.optString("id").trim()

                        if (sessionId.isNotBlank() &&
                            notifiedSessions.add(sessionId)
                        ) {
                            onRequestDetected(request)
                        }
                    }

                } catch (e: Exception) {
                    android.util.Log.e(
                        "RemoteCameraMonitor",
                        "Unable to check camera requests",
                        e
                    )
                }

                delay(POLL_INTERVAL)
            }
        }
    }

    @Synchronized
    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }
}
