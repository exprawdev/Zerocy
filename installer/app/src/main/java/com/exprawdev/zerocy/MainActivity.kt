
package com.exprawdev.zerocy

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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

    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val user = firebaseAuth.currentUser
        userEmail = user?.email
        userName = user?.displayName
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        auth = FirebaseAuth.getInstance()
        credentialManager = CredentialManager.create(this)
        auth.addAuthStateListener(authListener)

        setContent {
            ZerocyApp(
                userEmail = userEmail,
                userName = userName,
                errorMessage = errorMessage,
                isLoading = isLoading,
                onGoogleSignIn = { signInWithGoogle() },
                onSignOut = { signOut() }
            )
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
                    e.localizedMessage ?: "Google sign-in cancelled."

            } catch (e: Exception) {
                isLoading = false
                errorMessage =
                    e.localizedMessage ?: "An unexpected error occurred."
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
    onGoogleSignIn: () -> Unit,
    onSignOut: () -> Unit
) {
    val blue = Color(0xFF1675C8)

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
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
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

                Spacer(modifier = Modifier.height(32.dp))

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

                            Spacer(modifier = Modifier.height(12.dp))

                            Text(
                                text = "Sign in with your Google account " +
                                    "to continue.",
                                fontSize = 14.sp,
                                color = Color.DarkGray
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
                            Text(
                                text = "Account Connected",
                                fontSize = 21.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Spacer(modifier = Modifier.height(16.dp))

                            Text(
                                text = userName ?: "Google User",
                                fontWeight = FontWeight.SemiBold
                            )

                            Text(
                                text = userEmail,
                                color = Color.DarkGray,
                                fontSize = 14.sp
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            Text(
                                text = "Perangkat belum terhubung.",
                                color = blue,
                                fontWeight = FontWeight.Medium
                            )

                            Spacer(modifier = Modifier.height(20.dp))

                            OutlinedButton(
                                onClick = onSignOut,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign Out")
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
            }
        }
    }
}
