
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
import androidx.lifecycle.lifecycleScope
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.UserProfileChangeRequest
import kotlinx.coroutines.launch

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {

    private lateinit var auth: FirebaseAuth
    private lateinit var credentialManager: CredentialManager

    private var userEmail by mutableStateOf<String?>(null)
    private var userName by mutableStateOf<String?>(null)
    private var errorMessage by mutableStateOf<String?>(null)
    private var isLoading by mutableStateOf(false)
    private var isSavingProfile by mutableStateOf(false)

    private var cameraGranted by mutableStateOf(false)
    private var microphoneGranted by mutableStateOf(false)
    private var usageAccessGranted by mutableStateOf(false)
    private var batteryExempt by mutableStateOf(false)

    private val authListener =
        FirebaseAuth.AuthStateListener { firebaseAuth ->
            val user = firebaseAuth.currentUser
            userEmail = user?.email
            userName = user?.displayName
        }

    private val locationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { results ->

            val locationGranted =
                results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                results[Manifest.permission.ACCESS_COARSE_LOCATION] == true

            errorMessage = if (locationGranted) {
                "Location permission granted. Enable background access separately in Android settings."
            } else {
                "Location permission was not granted."
            }
        }

    private val cameraMicrophoneLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            refreshPermissionStatus()

            errorMessage = when {
                cameraGranted && microphoneGranted ->
                    "Camera and microphone permissions granted."

                cameraGranted ->
                    "Camera granted. Microphone permission is not enabled."

                microphoneGranted ->
                    "Microphone granted. Camera permission is not enabled."

                else ->
                    "Camera and microphone permissions were not granted."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        credentialManager = CredentialManager.create(this)

        auth.addAuthStateListener(authListener)

        refreshPermissionStatus()

        setContent {
            ZerocyApp(
                userEmail = userEmail,
                userName = userName,
                errorMessage = errorMessage,
                isLoading = isLoading,
                isSavingProfile = isSavingProfile,
                cameraGranted = cameraGranted,
                microphoneGranted = microphoneGranted,
                usageAccessGranted = usageAccessGranted,
                batteryExempt = batteryExempt,

                onGoogleSignIn = {
                    signInWithGoogle()
                },

                onSignOut = {
                    signOut()
                },

                onSaveProfile = { name ->
                    updateProfileName(name)
                },

                onRequestLocation = {
                    val permissions = mutableListOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )

                    if (Build.VERSION.SDK_INT >= 33) {
                        permissions.add(
                            Manifest.permission.POST_NOTIFICATIONS
                        )
                    }

                    locationPermissionLauncher.launch(
                        permissions.toTypedArray()
                    )
                },

                onRequestCameraMicrophone = {
                    cameraMicrophoneLauncher.launch(
                        arrayOf(
                            Manifest.permission.CAMERA,
                            Manifest.permission.RECORD_AUDIO
                        )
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

    override fun onResume() {
        super.onResume()

        if (::auth.isInitialized) {
            refreshPermissionStatus()
        }
    }

    private fun refreshPermissionStatus() {
        cameraGranted =
            checkSelfPermission(Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED

        microphoneGranted =
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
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
                val googleOption =
                    GetGoogleIdOption.Builder()
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(
                            getString(R.string.default_web_client_id)
                        )
                        .setAutoSelectEnabled(false)
                        .build()

                val request =
                    GetCredentialRequest.Builder()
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
                        ?: "An unexpected error occurred."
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

        val profileUpdates =
            UserProfileChangeRequest.Builder()
                .setDisplayName(cleanName)
                .build()

        user.updateProfile(profileUpdates)
            .addOnCompleteListener { task ->
                isSavingProfile = false

                if (task.isSuccessful) {
                    userName = cleanName
                    errorMessage =
                        "Profile name updated successfully."
                } else {
                    errorMessage =
                        task.exception?.localizedMessage
                            ?: "Unable to update profile name."
                }
            }
    }

    private fun signOut() {
        auth.signOut()
        errorMessage = null

        lifecycleScope.launch {
            try {
                credentialManager.clearCredentialState(
                    androidx.credentials.ClearCredentialStateRequest()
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

        return powerManager.isIgnoringBatteryOptimizations(
            packageName
        )
    }

    override fun onDestroy() {
        if (::auth.isInitialized) {
            auth.removeAuthStateListener(authListener)
        }

        super.onDestroy()
    }
}

@Composable
fun ZerocyApp(
    userEmail: String?,
    userName: String?,
    errorMessage: String?,
    isLoading: Boolean,
    isSavingProfile: Boolean,
    cameraGranted: Boolean,
    microphoneGranted: Boolean,
    usageAccessGranted: Boolean,
    batteryExempt: Boolean,
    onGoogleSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onSaveProfile: (String) -> Unit,
    onRequestLocation: () -> Unit,
    onRequestCameraMicrophone: () -> Unit,
    onOpenBackgroundSettings: () -> Unit,
    onOpenUsageAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit
) {
    val blue = Color(0xFF1675C8)

    var showProfile by remember {
        mutableStateOf(false)
    }

    var editedName by remember(userName) {
        mutableStateOf(userName ?: "")
    }

    var pairingCode by remember {
        mutableStateOf("")
    }

    var pairingMessage by remember {
        mutableStateOf<String?>(null)
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = blue,
            background = Color(0xFFF4F7FB)
        )
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top
            ) {
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Zerocy",
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    color = blue
                )

                Text(
                    text = "Device Companion",
                    fontSize = 16.sp,
                    color = Color.DarkGray
                )

                Spacer(modifier = Modifier.height(24.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.White
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (userEmail == null) {
                            Text(
                                text = "Sign in to Zerocy",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                "Sign in with your Google account to continue."
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            Button(
                                onClick = onGoogleSignIn,
                                enabled = !isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        color = Color.White,
                                        strokeWidth = 2.dp
                                    )

                                    Spacer(
                                        modifier = Modifier.width(10.dp)
                                    )

                                    Text("Signing in...")
                                } else {
                                    Text("Continue with Google")
                                }
                            }

                        } else {
                            if (!showProfile) {
                                Text(
                                    text = "Account Connected",
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(userName ?: "Google User")

                                Text(
                                    userEmail,
                                    color = Color.DarkGray,
                                    fontSize = 14.sp
                                )

                                Spacer(modifier = Modifier.height(20.dp))

                                Button(
                                    onClick = {
                                        showProfile = true
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Profile")
                                }

                                Spacer(modifier = Modifier.height(18.dp))

                                Text(
                                    text = "Device Permissions",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Text(
                                    "Camera: ${
                                        if (cameraGranted) "Granted"
                                        else "Not granted"
                                    }"
                                )

                                Text(
                                    "Microphone: ${
                                        if (microphoneGranted) "Granted"
                                        else "Not granted"
                                    }"
                                )

                                OutlinedButton(
                                    onClick = onRequestCameraMicrophone,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Request Camera & Microphone")
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedButton(
                                    onClick = onRequestLocation,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Request Location Permission")
                                }

                                OutlinedButton(
                                    onClick = onOpenBackgroundSettings,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Background Location Settings")
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Text(
                                    text = "Usage Access: ${
                                        if (usageAccessGranted) "Enabled"
                                        else "Not enabled"
                                    }"
                                )

                                OutlinedButton(
                                    onClick = onOpenUsageAccess,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Open Usage Access Settings")
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                Text(
                                    text = if (batteryExempt) {
                                        "Battery optimization: Exempt"
                                    } else {
                                        "Battery optimization: Not exempt"
                                    },
                                    fontSize = 13.sp,
                                    color = if (batteryExempt) {
                                        Color(0xFF16834A)
                                    } else {
                                        Color.DarkGray
                                    }
                                )

                                OutlinedButton(
                                    onClick = onRequestBatteryExemption,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Disable Battery Optimization")
                                }

                                Spacer(modifier = Modifier.height(14.dp))

                                PermissionAccessPanel()

                                Spacer(modifier = Modifier.height(24.dp))

                                HorizontalDivider()

                                Spacer(modifier = Modifier.height(20.dp))

                                Text(
                                    text = "Connect to Zeropy",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                Spacer(modifier = Modifier.height(8.dp))

                                Text(
                                    text = "Enter the six-digit pairing code from Zeropy Parent.",
                                    fontSize = 14.sp
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                OutlinedTextField(
                                    value = pairingCode,
                                    onValueChange = { value ->
                                        pairingCode = value
                                            .filter { it.isDigit() }
                                            .take(6)

                                        pairingMessage = null
                                    },
                                    label = {
                                        Text("Pairing Code")
                                    },
                                    placeholder = {
                                        Text("123456")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                Button(
                                    onClick = {
                                        pairingMessage =
                                            "Pairing server integration is not available yet."
                                    },
                                    enabled = pairingCode.length == 6,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Connect Device")
                                }

                                if (pairingMessage != null) {
                                    Spacer(
                                        modifier = Modifier.height(10.dp)
                                    )

                                    Text(
                                        text = pairingMessage!!,
                                        color = Color(0xFF9A6700),
                                        fontSize = 13.sp
                                    )
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                Text(
                                    text = "Device status: Not connected",
                                    color = blue,
                                    fontWeight = FontWeight.Medium
                                )

                                Spacer(modifier = Modifier.height(24.dp))

                                HorizontalDivider()

                                Spacer(modifier = Modifier.height(16.dp))

                                OutlinedButton(
                                    onClick = onSignOut,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Sign Out")
                                }

                            } else {
                                Text(
                                    text = "Profile",
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold
                                )

                                Spacer(modifier = Modifier.height(16.dp))

                                Text(
                                    text = "Account email: $userEmail",
                                    fontSize = 13.sp,
                                    color = Color.DarkGray
                                )

                                Spacer(modifier = Modifier.height(20.dp))

                                OutlinedTextField(
                                    value = editedName,
                                    onValueChange = {
                                        editedName = it
                                    },
                                    label = {
                                        Text("Profile Name")
                                    },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                Spacer(modifier = Modifier.height(16.dp))

                                Button(
                                    onClick = {
                                        onSaveProfile(editedName)
                                    },
                                    enabled = !isSavingProfile &&
                                        editedName.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        if (isSavingProfile) {
                                            "Saving..."
                                        } else {
                                            "Save Profile Name"
                                        }
                                    )
                                }

                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedButton(
                                    onClick = {
                                        showProfile = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Back")
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                OutlinedButton(
                                    onClick = onSignOut,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Sign Out")
                                }
                            }
                        }

                        if (errorMessage != null) {
                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = errorMessage,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = "Version 1.0.0",
                    fontSize = 12.sp,
                    color = Color.Gray
                )

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
