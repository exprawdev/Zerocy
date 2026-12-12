
package com.exprawdev.zerocy

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object PairingApi {

    const val BASE_URL =
        "https://zeropy-api.exprawdev.workers.dev"

    private const val TAG = "ZerocyApi"
    private const val TELEMETRY_TAG = "ZerocyTelemetry"

    private const val PREFS = "zerocy_secure_pairing"
    private const val DEVICE_TOKEN = "device_token"
    private const val SESSION_TOKEN = "session_token"
    private const val KEY_ALIAS = "zerocy_pairing_key"

    data class PairingResult(
        val success: Boolean,
        val message: String,
        val connected: Boolean = false
    )

    private suspend fun getFirebaseIdToken(): String {
        val user = FirebaseAuth.getInstance().currentUser
            ?: throw Exception("Please sign in with Google first.")

        return suspendCancellableCoroutine { continuation ->
            user.getIdToken(true).addOnCompleteListener { task ->
                if (!continuation.isActive) {
                    return@addOnCompleteListener
                }

                if (task.isSuccessful) {
                    val token = task.result?.token

                    if (!token.isNullOrBlank()) {
                        continuation.resume(token)
                    } else {
                        continuation.resumeWithException(
                            Exception("Firebase ID Token is empty.")
                        )
                    }
                } else {
                    continuation.resumeWithException(
                        task.exception
                            ?: Exception("Unable to obtain Firebase ID Token.")
                    )
                }
            }
        }
    }

    suspend fun pair(
        context: Context,
        pairingCode: String
    ): PairingResult = withContext(Dispatchers.IO) {
        try {
            if (!pairingCode.matches(Regex("\\d{6}"))) {
                return@withContext PairingResult(
                    false,
                    "Enter a valid six-digit code."
                )
            }

            val firebaseToken = getFirebaseIdToken()

            val deviceName =
                "${Build.MANUFACTURER} ${Build.MODEL}".trim()

            val oldDeviceToken =
                readToken(context, DEVICE_TOKEN)

            val body = JSONObject().apply {
                put("pairing_code", pairingCode)
                put("device_name", deviceName)

                if (!oldDeviceToken.isNullOrBlank()) {
                    put("device_token", oldDeviceToken)
                }
            }

            val response = request(
                method = "POST",
                path = "/api/child/pair",
                body = body,
                bearerToken = firebaseToken
            )

            if (response.code !in 200..299) {
                return@withContext PairingResult(
                    false,
                    response.json.optString(
                        "message",
                        response.json.optString(
                            "error",
                            "Pairing failed."
                        )
                    )
                )
            }

            if (!response.json.optBoolean("success", false)) {
                return@withContext PairingResult(
                    false,
                    response.json.optString(
                        "message",
                        "Pairing failed."
                    )
                )
            }

            val deviceToken =
                response.json.optString("device_token")

            val sessionToken =
                response.json.optString("session_token")

            if (
                deviceToken.isBlank() ||
                sessionToken.isBlank()
            ) {
                return@withContext PairingResult(
                    false,
                    "Server response did not contain valid device tokens."
                )
            }

            saveToken(context, DEVICE_TOKEN, deviceToken)
            saveToken(context, SESSION_TOKEN, sessionToken)

            val reused =
                response.json.optBoolean(
                    "reused_existing_account",
                    false
                )

            PairingResult(
                true,
                if (reused) {
                    "Existing Zerocy account connected successfully."
                } else {
                    "New Zerocy account registered successfully."
                },
                true
            )

        } catch (e: Exception) {
            Log.e(TAG, "Pairing request failed", e)

            PairingResult(
                false,
                e.localizedMessage
                    ?: "Unable to connect to the pairing server."
            )
        }
    }

    suspend fun restoreConnection(
        context: Context
    ): PairingResult = withContext(Dispatchers.IO) {
        try {
            var sessionToken =
                readToken(context, SESSION_TOKEN)

            val deviceToken =
                readToken(context, DEVICE_TOKEN)

            if (
                sessionToken.isNullOrBlank() &&
                deviceToken.isNullOrBlank()
            ) {
                return@withContext PairingResult(
                    false,
                    "Device has not been paired yet."
                )
            }

            if (sessionToken.isNullOrBlank()) {
                val body = JSONObject().apply {
                    put("device_token", deviceToken)
                }

                val authResponse = request(
                    method = "POST",
                    path = "/api/child/auth",
                    body = body
                )

                if (authResponse.code !in 200..299) {
                    clearTokens(context)

                    return@withContext PairingResult(
                        false,
                        authResponse.json.optString(
                            "message",
                            "Device session could not be restored."
                        )
                    )
                }

                sessionToken =
                    authResponse.json.optString("session_token")

                if (sessionToken.isNullOrBlank()) {
                    return@withContext PairingResult(
                        false,
                        "Server did not return a session token."
                    )
                }

                saveToken(
                    context,
                    SESSION_TOKEN,
                    sessionToken
                )
            }

            val meResponse = request(
                method = "GET",
                path = "/api/child/me",
                bearerToken = sessionToken
            )

            if (meResponse.code !in 200..299) {
                clearTokens(context)

                return@withContext PairingResult(
                    false,
                    meResponse.json.optString(
                        "message",
                        "Device session is no longer valid."
                    )
                )
            }

            PairingResult(
                true,
                "Device is connected.",
                true
            )

        } catch (e: Exception) {
            Log.e(TAG, "Connection restoration failed", e)

            PairingResult(
                false,
                e.localizedMessage
                    ?: "Unable to check device connection."
            )
        }
    }

    suspend fun sendTelemetry(
        context: Context,
        batteryLevel: Int,
        latitude: Double,
        longitude: Double,
        accuracy: Float
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            if (batteryLevel !in 0..100) {
                Log.e(
                    TELEMETRY_TAG,
                    "Invalid battery level: $batteryLevel"
                )
                return@withContext false
            }

            if (
                !latitude.isFinite() ||
                !longitude.isFinite() ||
                latitude !in -90.0..90.0 ||
                longitude !in -180.0..180.0 ||
                !accuracy.isFinite() ||
                accuracy < 0f
            ) {
                Log.e(
                    TELEMETRY_TAG,
                    "Invalid GPS data: lat=$latitude lon=$longitude accuracy=$accuracy"
                )
                return@withContext false
            }

            Log.i(
                TELEMETRY_TAG,
                "Preparing telemetry: lat=$latitude lon=$longitude accuracy=$accuracy battery=$batteryLevel"
            )

            var sessionToken =
                readToken(context, SESSION_TOKEN)

            if (sessionToken.isNullOrBlank()) {
                Log.w(
                    TELEMETRY_TAG,
                    "Session token missing. Restoring connection."
                )

                val restored = restoreConnection(context)

                if (!restored.success) {
                    Log.e(
                        TELEMETRY_TAG,
                        "Session restoration failed: ${restored.message}"
                    )
                    return@withContext false
                }

                sessionToken =
                    readToken(context, SESSION_TOKEN)
            }

            if (sessionToken.isNullOrBlank()) {
                Log.e(
                    TELEMETRY_TAG,
                    "Session token unavailable after restoration."
                )
                return@withContext false
            }

            val body = JSONObject().apply {
                put("battery_level", batteryLevel)
                put("latitude", latitude)
                put("longitude", longitude)
                put("location_accuracy", accuracy.toDouble())
            }

            var result = request(
                method = "POST",
                path = "/api/child/telemetry",
                body = body,
                bearerToken = sessionToken
            )

            Log.i(
                TELEMETRY_TAG,
                "Telemetry response HTTP ${result.code}: ${result.json}"
            )

            if (result.code == 401) {
                Log.w(
                    TELEMETRY_TAG,
                    "Session expired. Attempting session restoration."
                )

                context.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                ).edit()
                    .remove(SESSION_TOKEN)
                    .apply()

                val restored = restoreConnection(context)

                if (!restored.success) {
                    Log.e(
                        TELEMETRY_TAG,
                        "Session restoration after HTTP 401 failed: ${restored.message}"
                    )
                    return@withContext false
                }

                sessionToken =
                    readToken(context, SESSION_TOKEN)

                if (sessionToken.isNullOrBlank()) {
                    Log.e(
                        TELEMETRY_TAG,
                        "Restored session token is empty."
                    )
                    return@withContext false
                }

                result = request(
                    method = "POST",
                    path = "/api/child/telemetry",
                    body = body,
                    bearerToken = sessionToken
                )

                Log.i(
                    TELEMETRY_TAG,
                    "Telemetry retry HTTP ${result.code}: ${result.json}"
                )
            }

            val success = result.code in 200..299

            if (success) {
                Log.i(
                    TELEMETRY_TAG,
                    "GPS telemetry successfully accepted by server."
                )
            } else {
                Log.e(
                    TELEMETRY_TAG,
                    "GPS telemetry rejected: HTTP ${result.code}, response=${result.json}"
                )
            }

            success

        } catch (e: Exception) {
            Log.e(
                TELEMETRY_TAG,
                "Telemetry exception: ${e.message}",
                e
            )
            false
        }
    }

    fun clearTokens(context: Context) {
        context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).edit()
            .remove(DEVICE_TOKEN)
            .remove(SESSION_TOKEN)
            .apply()
    }

    private data class ApiResponse(
        val code: Int,
        val json: JSONObject
    )

    private fun request(
        method: String,
        path: String,
        body: JSONObject? = null,
        bearerToken: String? = null
    ): ApiResponse {

        val connection =
            URL(BASE_URL + path).openConnection()
                as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            if (body != null) {
                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )
            }

            if (!bearerToken.isNullOrBlank()) {
                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $bearerToken"
                )
            }

            if (body != null) {
                connection.outputStream.use { output ->
                    output.write(
                        body.toString().toByteArray(Charsets.UTF_8)
                    )
                }
            }

            val status = connection.responseCode

            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val responseText =
                stream?.bufferedReader()?.use {
                    it.readText()
                } ?: "{}"

            val json = try {
                JSONObject(responseText)
            } catch (_: Exception) {
                JSONObject().put(
                    "raw_response",
                    responseText
                )
            }

            Log.d(
                TAG,
                "$method $path -> HTTP $status"
            )

            if (status !in 200..299) {
                Log.e(
                    TAG,
                    "Server rejected $path: HTTP $status, response=$json"
                )
            }

            return ApiResponse(status, json)

        } catch (e: Exception) {
            Log.e(
                TAG,
                "HTTP request failed: $method $path",
                e
            )
            throw e

        } finally {
            connection.disconnect()
        }
    }

    private fun saveToken(
        context: Context,
        name: String,
        value: String
    ) {
        val encrypted = encrypt(value)

        context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).edit()
            .putString(name, encrypted)
            .apply()
    }

    private fun readToken(
        context: Context,
        name: String
    ): String? {

        val encrypted = context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).getString(name, null) ?: return null

        return try {
            decrypt(encrypted)
        } catch (e: Exception) {
            Log.e(TAG, "Unable to decrypt stored token: $name", e)
            clearTokens(context)
            null
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore =
            KeyStore.getInstance("AndroidKeyStore")

        keyStore.load(null)

        val existingKey =
            keyStore.getKey(KEY_ALIAS, null) as? SecretKey

        if (existingKey != null) {
            return existingKey
        }

        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            "AndroidKeyStore"
        )

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or
                KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(
                KeyProperties.ENCRYPTION_PADDING_NONE
            )
            .setRandomizedEncryptionRequired(true)
            .build()

        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(value: String): String {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding")

        cipher.init(
            Cipher.ENCRYPT_MODE,
            getOrCreateKey()
        )

        val encrypted =
            cipher.doFinal(value.toByteArray(Charsets.UTF_8))

        val combined = cipher.iv + encrypted

        return Base64.encodeToString(
            combined,
            Base64.NO_WRAP
        )
    }

    private fun decrypt(value: String): String {
        val combined =
            Base64.decode(value, Base64.NO_WRAP)

        require(combined.size > 12) {
            "Encrypted token data is invalid."
        }

        val iv = combined.copyOfRange(0, 12)
        val encrypted =
            combined.copyOfRange(12, combined.size)

        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding")

        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(128, iv)
        )

        return String(
            cipher.doFinal(encrypted),
            Charsets.UTF_8
        )
    }
}
