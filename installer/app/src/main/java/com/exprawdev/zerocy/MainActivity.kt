package com.exprawdev.zerocy

import android.Manifest
import android.app.AppOpsManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.launch
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ZerocyBlue = Color(0xFF1675C8)
private val ZerocyDark = Color(0xFF123456)
private val ZerocyBackground = Color(0xFFF3F7FC)
private val ZerocyGreen = Color(0xFF16834A)
private val ZerocyRed = Color(0xFFCC4242)

class MainActivity : ComponentActivity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var credentialManager: CredentialManager
    private lateinit var activityLocationTracker: ActivityLocationTracker

    private var userEmail by mutableStateOf<String?>(null)
    private var userName by mutableStateOf<String?>(null)
    private var userPhotoUrl by mutableStateOf<String?>(null)
    private var errorMessage by mutableStateOf<String?>(null)
    private var isLoading by mutableStateOf(false)
    private var isSavingProfile by mutableStateOf(false)

    private var pairingConnected by mutableStateOf(false)
    private var pairingLoading by mutableStateOf(false)
    private var pairingMessage by mutableStateOf<String?>(null)

    private var cameraGranted by mutableStateOf(false)
    private var usageAccessGranted by mutableStateOf(false)
    private var batteryExempt by mutableStateOf(false)

    // Remote Camera session handling.
    private var pendingRemoteCameraSessionId: String? = null
    private var activeRemoteCameraSessionId: String? = null

    private val authListener =
        FirebaseAuth.AuthStateListener { firebaseAuth ->

            val user = firebaseAuth.currentUser

            userEmail = user?.email
            userName = user?.displayName
            userPhotoUrl = user?.photoUrl?.toString()
        }

    private val locationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->

            val granted =
                results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                results[Manifest.permission.ACCESS_COARSE_LOCATION] == true

            refreshPermissionStatus()

            if (granted && pairingConnected) {
                startLocationSharingIfReady()
            }

            errorMessage = if (granted) {
                "Location permission granted."
            } else {
                "Location permission was not granted."
            }
        }

    private val cameraPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->

            refreshPermissionStatus()

            if (granted && pairingConnected) {
                val pendingSession = pendingRemoteCameraSessionId

                if (!pendingSession.isNullOrBlank()) {
                    startRemoteCameraSession(pendingSession)
                } else {
                    startRemoteCameraMonitor()
                }
            }

            errorMessage = if (granted) {
                "Camera permission granted."
            } else {
                "Camera permission was not granted."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        captureRemoteCameraIntent(intent)

        auth = FirebaseAuth.getInstance()
        credentialManager = CredentialManager.create(this)
        activityLocationTracker = ActivityLocationTracker(this)

        // Hentikan service lokasi lama agar tidak berjalan bersamaan
        // dengan ActivityLocationTracker dan WorkManager.
        stopService(
            Intent(this, LocationSharingService::class.java)
        )

        auth.addAuthStateListener(authListener)

        refreshPermissionStatus()

        lifecycleScope.launch {
            try {
                val result =
                    PairingApi.restoreConnection(this@MainActivity)

                pairingConnected = result.connected

                pairingMessage =
                    if (result.connected) result.message else null

                if (result.connected) {
                    registerFcmToken()
                    startLocationSharingIfReady()

                    val pendingSession =
                        pendingRemoteCameraSessionId

                    if (!pendingSession.isNullOrBlank()) {
                        startRemoteCameraSession(pendingSession)
                    } else {
                        startRemoteCameraMonitor()
                    }
                } else {
                    activityLocationTracker.stop()
                    BackgroundLocationWorker.cancel(this@MainActivity)
                }

            } catch (e: Exception) {

                pairingConnected = false
                activityLocationTracker.stop()
                BackgroundLocationWorker.cancel(this@MainActivity)

                pairingMessage =
                    e.localizedMessage
                        ?: "Unable to restore connection."
            }
        }

        setContent {
            ZerocyApp(
                userEmail = userEmail,
                userName = userName,
                userPhotoUrl = userPhotoUrl,
                errorMessage = errorMessage,
                isLoading = isLoading,
                isSavingProfile = isSavingProfile,
                cameraGranted = cameraGranted,
                usageAccessGranted = usageAccessGranted,
                batteryExempt = batteryExempt,
                pairingConnected = pairingConnected,
                pairingLoading = pairingLoading,
                pairingMessage = pairingMessage,

                onGoogleSignIn = {
                    signInWithGoogle()
                },

                onSignOut = {
                    signOut()
                },

                onSaveProfile = {
                    updateProfileName(it)
                },

                onPairDevice = {
                    connectDevice(it)
                },

                onRequestLocation = {
                    val permissions = mutableListOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )

                    // POST_NOTIFICATIONS tidak diminta untuk pelacakan lokasi.
                    locationPermissionLauncher.launch(
                        permissions.toTypedArray()
                    )
                },

                onRequestCamera = {
                    cameraPermissionLauncher.launch(
                        Manifest.permission.CAMERA
                    )
                },

                onOpenBackgroundSettings = {
                    openAppSettings()
                },

                onOpenUsageAccess = {
                    openUsageAccessSettings()
                },

                onRequestBatteryExemption = {
                    requestBatteryExemption()
                }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)

        setIntent(intent)
        captureRemoteCameraIntent(intent)

        val pendingSession = pendingRemoteCameraSessionId

        if (pairingConnected && !pendingSession.isNullOrBlank()) {
            startRemoteCameraSession(pendingSession)
        }
    }

    private fun captureRemoteCameraIntent(sourceIntent: Intent?) {

        if (sourceIntent == null) return

        val isRemoteCameraRequest =
            sourceIntent.getBooleanExtra(
                "remote_camera_request",
                false
            )

        if (!isRemoteCameraRequest) return

        val sessionId = sourceIntent.getStringExtra(
            "remote_camera_session_id"
        )?.trim()

        if (!sessionId.isNullOrBlank()) {
            pendingRemoteCameraSessionId = sessionId
        } else {
            errorMessage = "Invalid Remote Camera session."
        }

        sourceIntent.removeExtra("remote_camera_request")
        sourceIntent.removeExtra("remote_camera_session_id")
    }

    override fun onResume() {
        super.onResume()

        if (::auth.isInitialized) {
            refreshPermissionStatus()
        }

        if (pairingConnected) {
            registerFcmToken()
            startLocationSharingIfReady()

            val pendingSession = pendingRemoteCameraSessionId

            if (!pendingSession.isNullOrBlank()) {
                startRemoteCameraSession(pendingSession)
            } else {
                startRemoteCameraMonitor()
            }
        }
    }

    override fun onPause() {
        if (::activityLocationTracker.isInitialized) {
            activityLocationTracker.stop()
        }

        if (pairingConnected && hasBackgroundLocationPermission()) {
            BackgroundLocationWorker.schedule(this)
        } else {
            BackgroundLocationWorker.cancel(this)
        }

        RemoteCameraMonitor.stop()
        super.onPause()
    }

    private fun startRemoteCameraMonitor() {

        if (!pairingConnected || !cameraGranted) {
            return
        }

        RemoteCameraMonitor.start(this) { request ->

            val sessionId = request.optString("id").trim()

            if (sessionId.isBlank()) {
                errorMessage = "Invalid Remote Camera session."
                return@start
            }

            startRemoteCameraSession(sessionId)
        }
    }

    private fun startRemoteCameraSession(sessionId: String) {

        val cleanSessionId = sessionId.trim()

        if (cleanSessionId.isBlank()) {
            errorMessage = "Invalid Remote Camera session."
            return
        }

        if (!pairingConnected) {
            pendingRemoteCameraSessionId = cleanSessionId
            errorMessage = "Connect this device to Zeropy first."
            return
        }

        if (!cameraGranted) {
            pendingRemoteCameraSessionId = cleanSessionId
            errorMessage = "Camera permission is required."
            return
        }

        if (activeRemoteCameraSessionId == cleanSessionId) {
            return
        }

        pendingRemoteCameraSessionId = null
        activeRemoteCameraSessionId = cleanSessionId

        errorMessage = "Starting Remote Camera..."

        RemoteCameraService.start(
            this,
            cleanSessionId
        )
    }

    private fun registerFcmToken() {

        if (!pairingConnected) return

        FirebaseMessaging.getInstance().token
            .addOnCompleteListener { task ->

                if (!task.isSuccessful) {
                    android.util.Log.e(
                        "ZerocyFCM",
                        "Unable to get FCM token",
                        task.exception
                    )
                    return@addOnCompleteListener
                }

                val token = task.result ?: return@addOnCompleteListener

                Thread {
                    try {
                        RemoteCameraApi.registerFcmToken(
                            applicationContext,
                            token
                        )

                        android.util.Log.d(
                            "ZerocyFCM",
                            "FCM token registered successfully"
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
    }

    private fun connectDevice(code: String) {

        if (pairingLoading || pairingConnected) {
            return
        }

        pairingLoading = true
        pairingMessage = "Connecting to Zeropy..."

        lifecycleScope.launch {
            try {
                val result = PairingApi.pair(
                    this@MainActivity,
                    code
                )

                pairingLoading = false
                pairingConnected = result.connected
                pairingMessage = result.message

                if (result.connected) {
                    registerFcmToken()
                    startLocationSharingIfReady()

                    val pendingSession =
                        pendingRemoteCameraSessionId

                    if (!pendingSession.isNullOrBlank()) {
                        startRemoteCameraSession(pendingSession)
                    } else {
                        startRemoteCameraMonitor()
                    }
                } else {
                    activityLocationTracker.stop()
                    BackgroundLocationWorker.cancel(this@MainActivity)
                }

            } catch (e: Exception) {

                pairingLoading = false
                pairingConnected = false
                activityLocationTracker.stop()
                BackgroundLocationWorker.cancel(this@MainActivity)

                pairingMessage =
                    e.localizedMessage
                        ?: "Unable to connect to Zeropy."
            }
        }
    }

    private fun hasLocationPermission(): Boolean {

        val fineLocation = checkSelfPermission(
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        val coarseLocation = checkSelfPermission(
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        return fineLocation || coarseLocation
    }

    private fun hasBackgroundLocationPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return hasLocationPermission()
        }

        return checkSelfPermission(
            Manifest.permission.ACCESS_BACKGROUND_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startLocationSharingIfReady() {

        if (!pairingConnected) {
            activityLocationTracker.stop()
            BackgroundLocationWorker.cancel(this)
            return
        }

        if (!hasLocationPermission()) {
            activityLocationTracker.stop()
            BackgroundLocationWorker.cancel(this)
            pairingMessage =
                "Connected. Please grant location permission."
            return
        }

        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            // Saat aplikasi terlihat, target pembaruan lokasi 5 detik.
            BackgroundLocationWorker.cancel(this)
            activityLocationTracker.start()

            pairingMessage =
                "Connected. Location updates are active."
        } else {
            // Saat aplikasi tidak terlihat, gunakan WorkManager.
            activityLocationTracker.stop()

            if (hasBackgroundLocationPermission()) {
                BackgroundLocationWorker.schedule(this)
                pairingMessage =
                    "Connected. Background location updates are scheduled."
            } else {
                BackgroundLocationWorker.cancel(this)
                pairingMessage =
                    "Connected. Allow background location in app settings."
            }
        }
    }

    private fun refreshPermissionStatus() {

        cameraGranted =
            checkSelfPermission(Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

        usageAccessGranted = isUsageAccessGranted()
        batteryExempt = isBatteryExempt()
    }

    private fun isUsageAccessGranted(): Boolean {

        val appOps =
            getSystemService(APP_OPS_SERVICE) as AppOpsManager

        @Suppress("DEPRECATION")
        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            android.os.Process.myUid(),
            packageName
        )

        return mode == AppOpsManager.MODE_ALLOWED
    }
        private fun openUsageAccessSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            )
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    private fun signInWithGoogle() {

        if (isLoading) return

        isLoading = true
        errorMessage = null

        lifecycleScope.launch {
            try {
                val googleOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(
                        getString(R.string.default_web_client_id)
                    )
                    .setAutoSelectEnabled(false)
                    .build()

                val request = GetCredentialRequest.Builder()
                    .addCredentialOption(googleOption)
                    .build()

                val result = credentialManager.getCredential(
                    context = this@MainActivity,
                    request = request
                )

                val googleCredential =
                    GoogleIdTokenCredential.createFrom(
                        result.credential.data
                    )

                val firebaseCredential =
                    GoogleAuthProvider.getCredential(
                        googleCredential.idToken,
                        null
                    )

                auth.signInWithCredential(firebaseCredential)
                    .addOnCompleteListener { task ->

                        isLoading = false

                        if (!task.isSuccessful) {
                            errorMessage =
                                task.exception?.localizedMessage
                                    ?: "Google sign-in failed."
                        }
                    }

            } catch (e: GetCredentialException) {

                isLoading = false

                errorMessage =
                    e.localizedMessage
                        ?: "Google sign-in cancelled."

            } catch (e: Exception) {

                isLoading = false

                errorMessage =
                    e.localizedMessage
                        ?: "Unexpected error occurred."
            }
        }
    }

    private fun updateProfileName(name: String) {

        val cleanName = name.trim()
        val user = auth.currentUser

        if (user == null || cleanName.isBlank()) {
            errorMessage = "Please enter a valid profile name."
            return
        }

        isSavingProfile = true
        errorMessage = null

        val updates = UserProfileChangeRequest.Builder()
            .setDisplayName(cleanName)
            .build()

        user.updateProfile(updates).addOnCompleteListener { task ->

            isSavingProfile = false

            if (task.isSuccessful) {
                userName = cleanName
                errorMessage = "Profile name updated successfully."
            } else {
                errorMessage =
                    task.exception?.localizedMessage
                        ?: "Unable to update profile."
            }
        }
    }

    private fun signOut() {

        auth.signOut()
        errorMessage = null

        lifecycleScope.launch {
            try {
                credentialManager.clearCredentialState(
                    ClearCredentialStateRequest()
                )
            } catch (_: Exception) {
                // Firebase session is already signed out.
            }
        }
    }

    private fun openAppSettings() {

        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )

        startActivity(intent)
    }

    private fun requestBatteryExemption() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )

                startActivity(intent)

            } catch (_: Exception) {
                openAppSettings()
            }
        }
    }

    private fun isBatteryExempt(): Boolean {

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true
        }

        val powerManager =
            getSystemService(POWER_SERVICE) as PowerManager

        return powerManager.isIgnoringBatteryOptimizations(packageName)
    }

    override fun onDestroy() {

        if (::auth.isInitialized) {
            auth.removeAuthStateListener(authListener)
        }

        if (::activityLocationTracker.isInitialized) {
            activityLocationTracker.release()
        }

        super.onDestroy()
    }
}

@Composable
fun ZerocyApp(
    userEmail: String?,
    userName: String?,
    userPhotoUrl: String?,
    errorMessage: String?,
    isLoading: Boolean,
    isSavingProfile: Boolean,
    cameraGranted: Boolean,
    usageAccessGranted: Boolean,
    batteryExempt: Boolean,
    pairingConnected: Boolean,
    pairingLoading: Boolean,
    pairingMessage: String?,
    onGoogleSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSaveProfile: (String) -> Unit,
    onPairDevice: (String) -> Unit,
    onRequestLocation: () -> Unit,
    onRequestCamera: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {

    var showProfile by remember {
        mutableStateOf(false)
    }

    var editedName by remember(userName) {
        mutableStateOf(userName ?: "")
    }

    var pairingCode by remember {
        mutableStateOf("")
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = ZerocyBlue,
            background = ZerocyBackground,
            surface = Color.White
        )
    ) {

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = ZerocyBackground
        ) {

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            ZerocyBlue,
                            RoundedCornerShape(
                                bottomStart = 28.dp,
                                bottomEnd = 28.dp
                            )
                        )
                        .padding(
                            horizontal = 24.dp,
                            vertical = 30.dp
                        )
                ) {

                    Column {

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {

                            Column(
                                modifier = Modifier.weight(1f)
                            ) {

                                Text(
                                    "ZEROCY",
                                    fontSize = 27.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White
                                )

                                Text(
                                    "Device Companion",
                                    fontSize = 14.sp,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }

                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.18f)
                            ) {

                                Text(
                                    "Z",
                                    modifier = Modifier.padding(
                                        horizontal = 15.dp,
                                        vertical = 8.dp
                                    ),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(22.dp))

                        Text(
                            "Your device,\nconnected and protected.",
                            fontSize = 23.sp,
                            lineHeight = 30.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(top = 18.dp, bottom = 30.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {

                    if (userEmail == null) {

                        ElevatedCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(22.dp)
                        ) {

                            Column(
                                modifier = Modifier.padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {

                                Text(
                                    "Welcome to Zerocy",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ZerocyDark
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    "Sign in with Google to set up this device.",
                                    color = Color.DarkGray
                                )

                                Spacer(modifier = Modifier.height(22.dp))

                                Button(
                                    onClick = onGoogleSignIn,
                                    enabled = !isLoading,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(52.dp),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color.White,
                                        contentColor = Color(0xFF3C4043)
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        Color(0xFFDADCE0)
                                    )
                                ) {

                                    if (isLoading) {

                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            color = Color(0xFF4285F4),
                                            strokeWidth = 2.dp
                                        )

                                        Spacer(
                                            modifier = Modifier.width(12.dp)
                                        )

                                        Text("Signing in...")

                                    } else {

                                        Image(
                                            painter = painterResource(
                                                R.drawable.google_logo
                                            ),
                                            contentDescription = "Google",
                                            modifier = Modifier.size(22.dp)
                                        )

                                        Spacer(
                                            modifier = Modifier.width(12.dp)
                                        )

                                        Text(
                                            "Continue with Google",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }

                    } else {

                        if (showProfile) {

                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp)
                            ) {

                                Column(
                                    modifier = Modifier.padding(20.dp)
                                ) {

                                    Text(
                                        "Account Profile",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ZerocyDark
                                    )

                                    Spacer(modifier = Modifier.height(8.dp))

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {

                                        GoogleProfileAvatar(
                                            photoUrl = userPhotoUrl,
                                            displayName = userName,
                                            size = 58.dp
                                        )

                                        Spacer(
                                            modifier = Modifier.width(12.dp)
                                        )

                                        Column {

                                            Text(
                                                userName ?: "Google User",
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ZerocyDark
                                            )

                                            Text(
                                                userEmail,
                                                fontSize = 12.sp,
                                                color = Color.Gray
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(18.dp))

                                    OutlinedTextField(
                                        value = editedName,
                                        onValueChange = {
                                            editedName = it
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        label = {
                                            Text("Profile Name")
                                        },
                                        singleLine = true,
                                        shape = RoundedCornerShape(14.dp)
                                    )

                                    Spacer(modifier = Modifier.height(14.dp))

                                    Button(
                                        onClick = {
                                            onSaveProfile(editedName)
                                        },
                                        enabled = !isSavingProfile &&
                                            editedName.isNotBlank(),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {

                                        Text(
                                            if (isSavingProfile) {
                                                "Saving..."
                                            } else {
                                                "Save Profile"
                                            }
                                        )
                                    }

                                    TextButton(
                                        onClick = {
                                            showProfile = false
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Back to Dashboard")
                                    }
                                }
                            }

                        } else {

                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp)
                            ) {

                                Column(
                                    modifier = Modifier.padding(18.dp)
                                ) {

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {

                                        GoogleProfileAvatar(
                                            photoUrl = userPhotoUrl,
                                            displayName = userName,
                                            size = 48.dp
                                        )

                                        Spacer(
                                            modifier = Modifier.width(12.dp)
                                        )

                                        Column(
                                            modifier = Modifier.weight(1f)
                                        ) {

                                            Text(
                                                userName ?: "Google User",
                                                fontSize = 17.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ZerocyDark
                                            )

                                            Text(
                                                userEmail,
                                                fontSize = 12.sp,
                                                color = Color.Gray,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        TextButton(
                                            onClick = {
                                                showProfile = true
                                            }
                                        ) {
                                            Text("Profile")
                                        }
                                    }

                                    Spacer(modifier = Modifier.height(14.dp))

                                    HorizontalDivider(
                                        color = Color(0xFFE9EEF5)
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    Text(
                                        "Google account connected",
                                        fontSize = 13.sp,
                                        color = ZerocyGreen,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }

                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp)
                            ) {

                                Column(
                                    modifier = Modifier.padding(20.dp)
                                ) {

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {

                                        Column(
                                            modifier = Modifier.weight(1f)
                                        ) {

                                            Text(
                                                "Device Connection",
                                                fontSize = 20.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = ZerocyDark
                                            )

                                            Text(
                                                "Connection to Zeropy Parent",
                                                fontSize = 13.sp,
                                                color = Color.Gray
                                            )
                                        }

                                        ConnectionBadge(pairingConnected)
                                    }

                                    Spacer(modifier = Modifier.height(20.dp))

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (pairingConnected) {
                                                    Color(0xFFE8F7EE)
                                                } else {
                                                    Color(0xFFF0F4F9)
                                                },
                                                RoundedCornerShape(16.dp)
                                            )
                                            .padding(16.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                                                                Box(
                                            modifier = Modifier
                                                .size(12.dp)
                                                .background(
                                                    if (pairingConnected) {
                                                        ZerocyGreen
                                                    } else {
                                                        Color.Gray
                                                    },
                                                    CircleShape
                                                )
                                        )

                                        Spacer(
                                            modifier = Modifier.width(10.dp)
                                        )

                                        Column {
                                            Text(
                                                if (pairingConnected) {
                                                    "Device connected"
                                                } else {
                                                    "Waiting for connection"
                                                },
                                                fontWeight = FontWeight.Bold,
                                                color = if (pairingConnected) {
                                                    ZerocyGreen
                                                } else {
                                                    ZerocyDark
                                                }
                                            )

                                            Text(
                                                if (pairingConnected) {
                                                    "This device is paired with Zeropy."
                                                } else {
                                                    "Enter your Parent pairing code below."
                                                },
                                                fontSize = 12.sp,
                                                color = Color.DarkGray
                                            )
                                        }
                                    }

                                    if (!pairingConnected) {

                                        Spacer(modifier = Modifier.height(18.dp))

                                        Text(
                                            "Pair your device",
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = ZerocyDark
                                        )

                                        Spacer(modifier = Modifier.height(6.dp))

                                        Text(
                                            "Enter the six-digit code displayed in Zeropy Parent.",
                                            fontSize = 13.sp,
                                            color = Color.Gray
                                        )

                                        Spacer(modifier = Modifier.height(14.dp))

                                        OutlinedTextField(
                                            value = pairingCode,
                                            onValueChange = {
                                                pairingCode = it
                                                    .filter { c -> c.isDigit() }
                                                    .take(6)
                                            },
                                            modifier = Modifier.fillMaxWidth(),
                                            label = {
                                                Text("6-digit pairing code")
                                            },
                                            placeholder = {
                                                Text("000000")
                                            },
                                            singleLine = true,
                                            enabled = !pairingLoading,
                                            keyboardOptions = KeyboardOptions(
                                                keyboardType = KeyboardType.Number
                                            ),
                                            shape = RoundedCornerShape(14.dp)
                                        )

                                        Spacer(modifier = Modifier.height(12.dp))

                                        Button(
                                            onClick = {
                                                onPairDevice(pairingCode)
                                            },
                                            enabled = pairingCode.length == 6 &&
                                                !pairingLoading,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(52.dp),
                                            shape = RoundedCornerShape(14.dp)
                                        ) {

                                            if (pairingLoading) {

                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(20.dp),
                                                    color = Color.White,
                                                    strokeWidth = 2.dp
                                                )

                                                Spacer(
                                                    modifier = Modifier.width(10.dp)
                                                )

                                                Text("Connecting...")

                                            } else {

                                                Text(
                                                    "Connect Device",
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }

                                    } else {

                                        Spacer(modifier = Modifier.height(14.dp))

                                        Text(
                                            "Pairing completed. Your device session is saved.",
                                            fontSize = 13.sp,
                                            color = ZerocyGreen
                                        )
                                    }

                                    if (pairingMessage != null) {

                                        Spacer(modifier = Modifier.height(12.dp))

                                        Text(
                                            pairingMessage,
                                            fontSize = 13.sp,
                                            color = if (pairingConnected) {
                                                ZerocyGreen
                                            } else {
                                                Color(0xFF9A6700)
                                            }
                                        )
                                    }
                                }
                            }

                            LocationSharingCard(
                                pairingConnected = pairingConnected
                            )

                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp)
                            ) {

                                Column(
                                    modifier = Modifier.padding(20.dp)
                                ) {

                                    Text(
                                        "Device Permissions",
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ZerocyDark
                                    )

                                    Text(
                                        "Manage the permissions required by this device.",
                                        fontSize = 13.sp,
                                        color = Color.Gray
                                    )

                                    Spacer(modifier = Modifier.height(16.dp))

                                    PermissionRow("Camera", cameraGranted)
                                    PermissionRow("Usage Access", usageAccessGranted)
                                    PermissionRow("Battery Optimization", batteryExempt)

                                    Spacer(modifier = Modifier.height(14.dp))

                                    OutlinedButton(
                                        onClick = onRequestCamera,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) {
                                        Text("Request Camera Permission")
                                    }

                                    OutlinedButton(
                                        onClick = onRequestLocation,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) {
                                        Text("Request Location Permission")
                                    }

                                    OutlinedButton(
                                        onClick = onOpenBackgroundSettings,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) {
                                        Text("Background Location Settings")
                                    }

                                    OutlinedButton(
                                        onClick = onOpenUsageAccess,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) {
                                        Text("Open Usage Access Settings")
                                    }

                                    OutlinedButton(
                                        onClick = onRequestBatteryExemption,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp),
                                        shape = RoundedCornerShape(13.dp)
                                    ) {
                                        Text("Disable Battery Optimization")
                                    }
                                }
                            }

                            ElevatedCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(22.dp)
                            ) {

                                Column(
                                    modifier = Modifier.padding(18.dp)
                                ) {

                                    Text(
                                        "Additional Access",
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = ZerocyDark
                                    )

                                    Spacer(modifier = Modifier.height(12.dp))

                                    PermissionAccessPanel()
                                }
                            }

                            if (errorMessage != null) {

                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color(0xFFFFEEEE)
                                ) {

                                    Text(
                                        errorMessage,
                                        modifier = Modifier.padding(14.dp),
                                        color = ZerocyRed,
                                        fontSize = 13.sp
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = onSignOut,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {

                                Text(
                                    "Sign Out",
                                    color = ZerocyRed
                                )
                            }
                        }
                    }
                }

                Text(
                    "ZEROCY  •  Version 1.0.0",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp),
                    fontSize = 11.sp,
                    color = Color.Gray
                )
            }
        }
    }
}

@Composable
private fun ConnectionBadge(connected: Boolean) {

    Surface(
        shape = RoundedCornerShape(30.dp),
        color = if (connected) {
            Color(0xFFE5F6EC)
        } else {
            Color(0xFFFFF2DE)
        }
    ) {

        Text(
            if (connected) "CONNECTED" else "NOT CONNECTED",
            modifier = Modifier.padding(
                horizontal = 11.dp,
                vertical = 7.dp
            ),
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            color = if (connected) {
                ZerocyGreen
            } else {
                Color(0xFF9A6700)
            }
        )
    }
}

@Composable
private fun PermissionRow(
    name: String,
    granted: Boolean
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {

        Text(
            name,
            modifier = Modifier.weight(1f),
            fontSize = 14.sp,
            color = ZerocyDark
        )

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (granted) {
                Color(0xFFE5F6EC)
            } else {
                Color(0xFFF0F1F3)
            }
        ) {

            Text(
                if (granted) "Enabled" else "Not enabled",
                modifier = Modifier.padding(
                    horizontal = 10.dp,
                    vertical = 5.dp
                ),
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (granted) {
                    ZerocyGreen
                } else {
                    Color.Gray
                }
            )
        }
    }
}
