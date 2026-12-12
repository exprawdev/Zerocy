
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
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpSender
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

class RemoteCameraService : Service() {

    companion object {
        const val ACTION_START =
            "com.exprawdev.zerocy.REMOTE_CAMERA_START"

        const val ACTION_STOP =
            "com.exprawdev.zerocy.REMOTE_CAMERA_STOP"

        const val EXTRA_SESSION_ID =
            "remote_camera_session_id"

        private const val TAG = "ZerocyRemoteCamera"
        private const val CHANNEL_ID = "zerocy_remote_camera"
        private const val NOTIFICATION_ID = 2002

        private const val STREAM_ID = "zerocy-camera-stream"

        fun start(context: Context, sessionId: String) {
            if (sessionId.isBlank()) return

            val intent = Intent(
                context,
                RemoteCameraService::class.java
            ).apply {
                action = ACTION_START
                putExtra(EXTRA_SESSION_ID, sessionId)
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to start camera service", e)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(
                context,
                RemoteCameraService::class.java
            ).apply {
                action = ACTION_STOP
            }

            try {
                context.startService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Unable to stop camera service", e)
            }
        }
    }

    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var sessionId: String? = null

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoSender: RtpSender? = null

    private var captureWidth = 1280
    private var captureHeight = 720
    private var captureFps = 30

    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null

    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null

    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var cameraCapturer: CameraVideoCapturer? = null

    private var lastSignalTimestamp = 0L
    private var lastControlTimestamp = 0L

    private val processedSignals = mutableSetOf<String>()
    private val processedControls = mutableSetOf<String>()

    private var signalMonitorJob: Job? = null
    private var controlMonitorJob: Job? = null

    private var isStarting = false
    private var isCameraRunning = false
    private var isStopping = false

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

            ACTION_STOP -> {
                stopCameraService()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val requestedSession =
                    intent.getStringExtra(EXTRA_SESSION_ID)

                if (requestedSession.isNullOrBlank()) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (
                    sessionId == requestedSession &&
                    (isStarting || isCameraRunning)
                ) {
                    return START_NOT_STICKY
                }

                if (sessionId != requestedSession) {
                    cancelMonitorJobs()
                    releaseCameraResources()
                    resetSessionState()
                }

                sessionId = requestedSession
                startCameraForeground()
            }

            else -> {
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun startCameraForeground() {
        if (isStarting || isCameraRunning || isStopping) return

        if (!hasCameraPermission()) {
            Log.e(TAG, "Camera permission is missing")
            stopSelf()
            return
        }

        try {
            val notification = createNotification()

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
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
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                )
            } else {
                startForeground(
                    NOTIFICATION_ID,
                    notification
                )
            }

        } catch (e: Exception) {
            Log.e(TAG, "Foreground service was blocked", e)
            stopSelf()
            return
        }

        isStarting = true

        serviceScope.launch {
            try {
                initializeWebRtc()
                startCameraCapture()
                createPeerConnection()
                createAndSendOffer()

                startSignalMonitor()
                startControlMonitor()

                isCameraRunning = true
                isStarting = false

                Log.i(TAG, "Remote Camera started")

            } catch (e: Exception) {
                Log.e(TAG, "Remote Camera startup failed", e)

                withContext(Dispatchers.Main) {
                    stopCameraService()
                }
            }
        }
    }

    private fun hasCameraPermission(): Boolean {
        return checkSelfPermission(
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasMicrophonePermission(): Boolean {
        return checkSelfPermission(
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun initializeWebRtc() {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions
                .builder(applicationContext)
                .createInitializationOptions()
        )

        eglBase = EglBase.create()

        val egl = eglBase
            ?: throw Exception("WebRTC EGL is unavailable.")

        val encoderFactory = DefaultVideoEncoderFactory(
            egl.eglBaseContext,
            true,
            true
        )

        val decoderFactory = DefaultVideoDecoderFactory(
            egl.eglBaseContext
        )

        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    private fun startCameraCapture() {
        if (!hasCameraPermission()) {
            throw SecurityException(
                "Camera permission was revoked."
            )
        }

        val enumerator = Camera2Enumerator(this)
        val cameraNames = enumerator.deviceNames

        if (cameraNames.isEmpty()) {
            throw Exception("No camera is available.")
        }

        val selectedCamera = cameraNames.firstOrNull {
            enumerator.isBackFacing(it)
        } ?: cameraNames.first()

        val capturer = enumerator.createCapturer(
            selectedCamera,
            null
        ) ?: throw Exception("Unable to initialize camera.")

        cameraCapturer = capturer

        val egl = eglBase
            ?: throw Exception("WebRTC EGL is unavailable.")

        val helper = SurfaceTextureHelper.create(
            "ZerocyCameraCapture",
            egl.eglBaseContext
        ) ?: throw Exception(
            "Unable to create camera texture helper."
        )

        surfaceTextureHelper = helper

        val source = factory!!.createVideoSource(false)
        videoSource = source

        capturer.initialize(
            helper,
            applicationContext,
            source.capturerObserver
        )

        val captureProfiles = listOf(
            Triple(1920, 1080, 30),
            Triple(1280, 720, 30),
            Triple(854, 480, 30)
        )

        var captureStarted = false

        for (profile in captureProfiles) {
            try {
                capturer.startCapture(
                    profile.first,
                    profile.second,
                    profile.third
                )

                captureWidth = profile.first
                captureHeight = profile.second
                captureFps = profile.third

                captureStarted = true

                Log.i(
                    TAG,
                    "Camera capture: ${captureWidth}x${captureHeight} @ ${captureFps} FPS"
                )

                break

            } catch (e: Exception) {
                Log.w(
                    TAG,
                    "Capture profile failed: ${profile.first}x${profile.second}",
                    e
                )

                try {
                    capturer.stopCapture()
                } catch (_: Exception) {
                }
            }
        }

        if (!captureStarted) {
            throw Exception(
                "Unable to start camera with supported capture profiles."
            )
        }

        videoTrack = factory!!.createVideoTrack(
            "zerocy-camera-video",
            source
        )

        videoTrack?.setEnabled(true)
    }

    private fun createPeerConnection() {
        val iceServers = listOf(
            PeerConnection.IceServer
                .builder("stun:stun.l.google.com:19302")
                .createIceServer()
        )

        val configuration =
            PeerConnection.RTCConfiguration(iceServers).apply {
                sdpSemantics =
                    PeerConnection.SdpSemantics.UNIFIED_PLAN
            }

        peerConnection = factory!!.createPeerConnection(
            configuration,
            createPeerObserver()
        ) ?: throw Exception(
            "Unable to create WebRTC connection."
        )

        val connection = peerConnection
            ?: throw Exception("Peer connection is missing.")

        val video = videoTrack
            ?: throw Exception("Camera video track is missing.")

        videoSender = connection.addTrack(
            video,
            listOf(STREAM_ID)
        )

        configureVideoSender()

        if (hasMicrophonePermission()) {
            createMicrophoneTrack(connection)
        } else {
            Log.i(
                TAG,
                "Microphone permission not granted. Video-only mode."
            )
        }
    }

    /**
     * Sets an upper bitrate and frame-rate limit for the outgoing camera track.
     *
     * WebRTC congestion control remains enabled and may lower the actual
     * bitrate below this ceiling when network capacity is limited.
     */
    private fun configureVideoSender() {
        val sender = videoSender ?: run {
            Log.w(TAG, "Video sender is not available yet.")
            return
        }

        try {
            val parameters = sender.parameters

            if (parameters.encodings.isEmpty()) {
                Log.w(TAG, "Video sender has no encoding parameters.")
                return
            }

            val maxBitrate = when {
                captureWidth >= 1920 -> 4_500_000
                captureWidth >= 1280 -> 2_500_000
                else -> 1_200_000
            }

            parameters.encodings.forEach { encoding ->
                encoding.maxBitrateBps = maxBitrate
                encoding.maxFramerate = captureFps
            }

            val applied = sender.setParameters(parameters)

            if (applied) {
                Log.i(
                    TAG,
                    "Video quality configured: ${captureWidth}x${captureHeight}, " +
                        "${captureFps} FPS, max bitrate=${maxBitrate / 1000} kbps"
                )
            } else {
                Log.e(TAG, "WebRTC rejected video quality parameters.")
            }

        } catch (e: Exception) {
            Log.e(TAG, "Unable to configure video quality.", e)
        }
    }

    private fun createMicrophoneTrack(
        connection: PeerConnection
    ) {
        if (!hasMicrophonePermission()) {
            Log.w(TAG, "Microphone permission is unavailable.")
            return
        }

        val constraints = MediaConstraints().apply {
            mandatory.add(
                MediaConstraints.KeyValuePair(
                    "googEchoCancellation",
                    "true"
                )
            )

            mandatory.add(
                MediaConstraints.KeyValuePair(
                    "googNoiseSuppression",
                    "true"
                )
            )

            mandatory.add(
                MediaConstraints.KeyValuePair(
                    "googAutoGainControl",
                    "true"
                )
            )
        }

        val source = factory!!.createAudioSource(constraints)
        audioSource = source

        val track = factory!!.createAudioTrack(
            "zerocy-microphone-audio",
            source
        )

        audioTrack = track
        track.setEnabled(true)

        connection.addTrack(
            track,
            listOf(STREAM_ID)
        )

        Log.i(TAG, "Microphone audio track added.")
    }

    private fun createPeerObserver(): PeerConnection.Observer {
        return object : PeerConnection.Observer {

            override fun onSignalingChange(
                state: PeerConnection.SignalingState
            ) {
                Log.d(TAG, "Signaling state: $state")
            }

            override fun onIceConnectionChange(
                state: PeerConnection.IceConnectionState
            ) {
                Log.i(TAG, "ICE connection: $state")

                if (
                    state == PeerConnection.IceConnectionState.FAILED ||
                    state == PeerConnection.IceConnectionState.CLOSED
                ) {
                    Log.e(TAG, "WebRTC connection failed or closed")
                }
            }

            override fun onIceConnectionReceivingChange(
                receiving: Boolean
            ) {
                Log.d(TAG, "ICE receiving: $receiving")
            }

            override fun onIceGatheringChange(
                state: PeerConnection.IceGatheringState
            ) {
                Log.d(TAG, "ICE gathering: $state")
            }

            override fun onIceCandidate(candidate: IceCandidate) {
                val payload = JSONObject().apply {
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                }

                serviceScope.launch {
                    sendSignal("ice", payload)
                }
            }

            override fun onIceCandidatesRemoved(
                candidates: Array<out IceCandidate>
            ) {
                Log.d(TAG, "ICE candidates removed")
            }

            override fun onAddStream(
                stream: org.webrtc.MediaStream
            ) {
                Log.d(TAG, "Remote stream added")
            }

            override fun onRemoveStream(
                stream: org.webrtc.MediaStream
            ) {
                Log.d(TAG, "Remote stream removed")
            }

            override fun onDataChannel(
                channel: org.webrtc.DataChannel
            ) {
                Log.d(TAG, "Data channel received")
            }

            override fun onRenegotiationNeeded() {
                Log.d(TAG, "WebRTC renegotiation requested")
            }

            override fun onAddTrack(
                receiver: org.webrtc.RtpReceiver,
                mediaStreams: Array<out org.webrtc.MediaStream>
            ) {
                Log.d(TAG, "Remote track received")
            }
        }
    }

    private fun createAndSendOffer() {
        val connection = peerConnection
            ?: throw Exception("Peer connection is missing.")

        connection.createOffer(
            object : SdpObserver {

                override fun onCreateSuccess(
                    description: SessionDescription
                ) {
                    connection.setLocalDescription(
                        object : SdpObserver {

                            override fun onSetSuccess() {
                                serviceScope.launch {
                                    val payload = JSONObject().apply {
                                        put(
                                            "type",
                                            description.type.canonicalForm()
                                        )
                                        put(
                                            "sdp",
                                            description.description
                                        )
                                    }

                                    sendSignal("offer", payload)
                                }
                            }

                            override fun onSetFailure(error: String) {
                                Log.e(
                                    TAG,
                                    "Unable to set local SDP: $error"
                                )
                            }

                            override fun onCreateSuccess(
                                description: SessionDescription
                            ) {
                            }

                            override fun onCreateFailure(error: String) {
                            }
                        },
                        description
                    )
                }

                override fun onCreateFailure(error: String) {
                    Log.e(TAG, "Offer creation failed: $error")
                }

                override fun onSetSuccess() {
                }

                override fun onSetFailure(error: String) {
                }
            },
            MediaConstraints()
        )
    }

    private suspend fun sendSignal(
        messageType: String,
        payload: JSONObject
    ) {
        val id = sessionId ?: return

        try {
            RemoteCameraApi.sendSignal(
                applicationContext,
                id,
                messageType,
                payload
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unable to send $messageType signal", e)
        }
    }

    private fun startSignalMonitor() {
        signalMonitorJob?.cancel()

        signalMonitorJob = serviceScope.launch {
            while (isActive && sessionId != null) {
                try {
                    val id = sessionId ?: break

                    val signals = RemoteCameraApi.getSignals(
                        applicationContext,
                        id,
                        lastSignalTimestamp
                    )

                    for (signal in signals) {
                        val signalId = signal.optString("id")

                        if (
                            signalId.isNotBlank() &&
                            !processedSignals.add(signalId)
                        ) {
                            continue
                        }

                        lastSignalTimestamp = maxOf(
                            lastSignalTimestamp,
                            signal.optLong("created_at", 0L)
                        )

                        if (
                            signal.optString("sender_role") != "parent"
                        ) {
                            continue
                        }

                        processSignal(signal)
                    }

                } catch (e: Exception) {
                    Log.e(TAG, "Signal polling failed", e)
                }

                delay(1000L)
            }
        }
    }

    private suspend fun processSignal(signal: JSONObject) {
        val type = signal.optString("message_type")
        val payload = signal.optJSONObject("payload")
            ?: JSONObject()

        when (type) {

            "answer" -> {
                val sdp = payload.optString("sdp")

                if (sdp.isNotBlank()) {
                    val description = SessionDescription(
                        SessionDescription.Type.ANSWER,
                        sdp
                    )

                    withContext(Dispatchers.Main) {
                        peerConnection?.setRemoteDescription(
                            object : SdpObserver {

                                override fun onSetSuccess() {
                                    Log.i(TAG, "Remote answer applied")
                                }

                                override fun onSetFailure(error: String) {
                                    Log.e(TAG, "Answer error: $error")
                                }

                                override fun onCreateSuccess(
                                    description: SessionDescription
                                ) {
                                }

                                override fun onCreateFailure(error: String) {
                                }
                            },
                            description
                        )
                    }
                }
            }

            "ice" -> {
                val candidate = payload.optString("candidate")
                val mid = payload.optString("sdpMid")
                val lineIndex = payload.optInt("sdpMLineIndex", 0)

                if (candidate.isNotBlank()) {
                    withContext(Dispatchers.Main) {
                        peerConnection?.addIceCandidate(
                            IceCandidate(
                                mid,
                                lineIndex,
                                candidate
                            )
                        )
                    }
                }
            }

            "end" -> {
                stopCameraService()
            }
        }
    }

    private fun startControlMonitor() {
        controlMonitorJob?.cancel()

        controlMonitorJob = serviceScope.launch {
            while (isActive && sessionId != null) {
                try {
                    val id = sessionId ?: break

                    val controls = RemoteCameraApi.getControls(
                        applicationContext,
                        id,
                        lastControlTimestamp
                    )

                    for (control in controls) {
                        val controlId = control.optString("id")

                        if (
                            controlId.isNotBlank() &&
                            !processedControls.add(controlId)
                        ) {
                            continue
                        }

                        lastControlTimestamp = maxOf(
                            lastControlTimestamp,
                            control.optLong("created_at", 0L)
                        )

                        if (
                            control.optString("sender_role") != "parent"
                        ) {
                            continue
                        }

                        when (control.optString("control_type")) {

                            "switch_camera" -> {
                                withContext(Dispatchers.Main) {
                                    switchCamera()
                                }
                            }

                            "stop_camera" -> {
                                stopCameraService()
                            }
                        }
                    }

                } catch (e: Exception) {
                    Log.e(TAG, "Control polling failed", e)
                }

                delay(1500L)
            }
        }
    }

    private fun switchCamera() {
        val capturer = cameraCapturer ?: return

        try {
            capturer.switchCamera(
                object : CameraVideoCapturer.CameraSwitchHandler {

                    override fun onCameraSwitchDone(
                        isFrontCamera: Boolean
                    ) {
                        Log.i(
                            TAG,
                            "Camera switched. Front: $isFrontCamera"
                        )
                    }

                    override fun onCameraSwitchError(error: String) {
                        Log.e(TAG, "Camera switch failed: $error")
                    }
                }
            )
        } catch (e: Exception) {
            Log.e(TAG, "Unable to switch camera", e)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Zerocy Remote Camera",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description =
                    "Shows when the Remote Camera is active."
            }

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val intent = Intent(
            this,
            MainActivity::class.java
        )

        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Zerocy Remote Camera")
            .setContentText("Remote Camera sedang aktif.")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun cancelMonitorJobs() {
        signalMonitorJob?.cancel()
        signalMonitorJob = null

        controlMonitorJob?.cancel()
        controlMonitorJob = null
    }

    private fun resetSessionState() {
        lastSignalTimestamp = 0L
        lastControlTimestamp = 0L

        processedSignals.clear()
        processedControls.clear()

        isStarting = false
        isCameraRunning = false
        isStopping = false
    }

    private fun releaseCameraResources() {
        try {
            cameraCapturer?.stopCapture()
        } catch (e: Exception) {
            Log.w(TAG, "Camera stop warning", e)
        }

        try {
            cameraCapturer?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Camera dispose warning", e)
        }
        cameraCapturer = null

        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Peer connection release warning", e)
        }
        peerConnection = null
        videoSender = null

        try {
            audioTrack?.setEnabled(false)
            audioTrack?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Audio track release warning", e)
        }
        audioTrack = null

        try {
            audioSource?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Audio source release warning", e)
        }
        audioSource = null

        try {
            videoTrack?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Video track release warning", e)
        }
        videoTrack = null

        try {
            videoSource?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Video source release warning", e)
        }
        videoSource = null

        try {
            surfaceTextureHelper?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Texture helper release warning", e)
        }
        surfaceTextureHelper = null

        try {
            factory?.dispose()
        } catch (e: Exception) {
            Log.w(TAG, "Factory release warning", e)
        }
        factory = null

        try {
            eglBase?.release()
        } catch (e: Exception) {
            Log.w(TAG, "EGL release warning", e)
        }
        eglBase = null

        isCameraRunning = false
        isStarting = false
    }

    private fun stopCameraService() {
        if (isStopping) return
        isStopping = true

        cancelMonitorJobs()

        val id = sessionId

        serviceScope.launch {
            try {
                if (!id.isNullOrBlank()) {
                    RemoteCameraApi.endSession(
                        applicationContext,
                        id
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unable to end remote session", e)
            }

            withContext(Dispatchers.Main) {
                releaseCameraResources()

                sessionId = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        cancelMonitorJobs()
        releaseCameraResources()
        sessionId = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
