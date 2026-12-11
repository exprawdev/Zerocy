
package com.exprawdev.zerocy

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object RemoteCameraApi {

    private const val BASE_URL =
        "https://zeropy-api.exprawdev.workers.dev"

    private const val PREFS =
        "zerocy_secure_pairing"

    private const val DEVICE_TOKEN =
        "device_token"

    private const val SESSION_TOKEN =
        "session_token"

    private const val KEY_ALIAS =
        "zerocy_pairing_key"

    suspend fun getPendingRequests(
        context: Context
    ): List<JSONObject> = withContext(Dispatchers.IO) {

        val result = authorizedRequest(
            context,
            "GET",
            "/api/child/remote-camera/pending"
        )

        val requests = result.optJSONArray("requests")
            ?: JSONArray()

        return@withContext jsonArrayToList(requests)
    }

    suspend fun respond(
        context: Context,
        sessionId: String,
        action: String
    ): JSONObject = withContext(Dispatchers.IO) {

        require(action == "accept" || action == "reject") {
            "Invalid camera response action."
        }

        val body = JSONObject().apply {
            put("session_id", sessionId)
            put("action", action)
        }

        return@withContext authorizedRequest(
            context,
            "POST",
            "/api/child/remote-camera/respond",
            body
        )
    }

    suspend fun sendSignal(
        context: Context,
        sessionId: String,
        messageType: String,
        payload: JSONObject
    ): JSONObject = withContext(Dispatchers.IO) {

        val body = JSONObject().apply {
            put("session_id", sessionId)
            put("message_type", messageType)
            put("payload", payload)
        }

        return@withContext authorizedRequest(
            context,
            "POST",
            "/api/child/remote-camera/signal",
            body
        )
    }

    suspend fun getSignals(
        context: Context,
        sessionId: String,
        after: Long = 0
    ): List<JSONObject> = withContext(Dispatchers.IO) {

        val encodedId = URLEncoder.encode(
            sessionId,
            "UTF-8"
        )

        val result = authorizedRequest(
            context,
            "GET",
            "/api/child/remote-camera/signals" +
                "?session_id=$encodedId&after=$after"
        )

        val signals = result.optJSONArray("signals")
            ?: JSONArray()

        return@withContext jsonArrayToList(signals)
    }

    suspend fun getControls(
        context: Context,
        sessionId: String,
        after: Long = 0
    ): List<JSONObject> = withContext(Dispatchers.IO) {

        val encodedId = URLEncoder.encode(
            sessionId,
            "UTF-8"
        )

        val result = authorizedRequest(
            context,
            "GET",
            "/api/child/remote-camera/controls" +
                "?session_id=$encodedId&after=$after"
        )

        val controls = result.optJSONArray("controls")
            ?: JSONArray()

        return@withContext jsonArrayToList(controls)
    }

    suspend fun endSession(
        context: Context,
        sessionId: String
    ): JSONObject = withContext(Dispatchers.IO) {

        val body = JSONObject().apply {
            put("session_id", sessionId)
        }

        return@withContext authorizedRequest(
            context,
            "POST",
            "/api/child/remote-camera/end",
            body
        )
    }

    // Register Firebase Cloud Messaging token.
    // Called from a background thread by RemoteCameraMessagingService.
    fun registerFcmToken(
        context: Context,
        token: String
    ): JSONObject {

        require(token.isNotBlank()) {
            "Firebase FCM token is empty."
        }

        require(token.length <= 4096) {
            "Firebase FCM token is too long."
        }

        val body = JSONObject().apply {
            put("fcm_token", token)
        }

        return authorizedRequest(
            context,
            "POST",
            "/api/child/fcm-token",
            body
        )
    }

    private fun authorizedRequest(
        context: Context,
        method: String,
        path: String,
        body: JSONObject? = null
    ): JSONObject {

        var token = readToken(
            context,
            SESSION_TOKEN
        )

        if (token.isNullOrBlank()) {
            token = restoreSession(context)
        }

        var result = request(
            method,
            path,
            body,
            token
        )

        if (result.first == 401) {
            context.getSharedPreferences(
                PREFS,
                Context.MODE_PRIVATE
            ).edit()
                .remove(SESSION_TOKEN)
                .apply()

            token = restoreSession(context)

            result = request(
                method,
                path,
                body,
                token
            )
        }

        if (result.first !in 200..299) {
            throw Exception(
                result.second.optString(
                    "message",
                    "Remote Camera API request failed."
                )
            )
        }

        if (!result.second.optBoolean("success", false)) {
            throw Exception(
                result.second.optString(
                    "message",
                    "Remote Camera request was unsuccessful."
                )
            )
        }

        return result.second
    }

    private fun restoreSession(
        context: Context
    ): String {

        val deviceToken = readToken(
            context,
            DEVICE_TOKEN
        ) ?: throw Exception(
            "Zerocy device token is missing. Pair this device again."
        )

        val body = JSONObject().apply {
            put("device_token", deviceToken)
        }

        val result = request(
            "POST",
            "/api/child/auth",
            body,
            null
        )

        if (result.first !in 200..299) {
            throw Exception(
                result.second.optString(
                    "message",
                    "Unable to restore Zerocy session."
                )
            )
        }

        val newToken = result.second.optString(
            "session_token"
        )

        if (newToken.isBlank()) {
            throw Exception(
                "Server did not return a valid session token."
            )
        }

        saveToken(
            context,
            SESSION_TOKEN,
            newToken
        )

        return newToken
    }

    private fun request(
        method: String,
        path: String,
        body: JSONObject?,
        bearerToken: String?
    ): Pair<Int, JSONObject> {

        val connection =
            URL(BASE_URL + path)
                .openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 15000

            connection.setRequestProperty(
                "Accept",
                "application/json"
            )

            if (!bearerToken.isNullOrBlank()) {
                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $bearerToken"
                )
            }

            if (body != null) {
                connection.doOutput = true

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json; charset=utf-8"
                )

                connection.outputStream.use { output ->
                    output.write(
                        body.toString().toByteArray(
                            Charsets.UTF_8
                        )
                    )
                }
            }

            val status = connection.responseCode

            val stream = if (status in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream
            }

            val text = stream
                ?.bufferedReader()
                ?.use { it.readText() }
                ?: "{}"

            val json = try {
                JSONObject(text)
            } catch (_: Exception) {
                JSONObject()
            }

            return Pair(status, json)

        } finally {
            connection.disconnect()
        }
    }

    private fun jsonArrayToList(
        array: JSONArray
    ): List<JSONObject> {

        val result = mutableListOf<JSONObject>()

        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)

            if (item != null) {
                result.add(item)
            }
        }

        return result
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
        } catch (_: Exception) {
            null
        }
    }

    private fun getKey(): SecretKey {

        val keyStore = KeyStore.getInstance(
            "AndroidKeyStore"
        )

        keyStore.load(null)

        return keyStore.getKey(
            KEY_ALIAS,
            null
        ) as? SecretKey
            ?: throw Exception(
                "Zerocy encryption key is unavailable."
            )
    }

    private fun encrypt(
        value: String
    ): String {

        val cipher = Cipher.getInstance(
            "AES/GCM/NoPadding"
        )

        cipher.init(
            Cipher.ENCRYPT_MODE,
            getKey()
        )

        val encrypted = cipher.doFinal(
            value.toByteArray(Charsets.UTF_8)
        )

        val combined = cipher.iv + encrypted

        return Base64.encodeToString(
            combined,
            Base64.NO_WRAP
        )
    }

    private fun decrypt(
        value: String
    ): String {

        val combined = Base64.decode(
            value,
            Base64.NO_WRAP
        )

        require(combined.size > 12) {
            "Invalid encrypted token."
        }

        val iv = combined.copyOfRange(
            0,
            12
        )

        val encrypted = combined.copyOfRange(
            12,
            combined.size
        )

        val cipher = Cipher.getInstance(
            "AES/GCM/NoPadding"
        )

        cipher.init(
            Cipher.DECRYPT_MODE,
            getKey(),
            GCMParameterSpec(128, iv)
        )

        return String(
            cipher.doFinal(encrypted),
            Charsets.UTF_8
        )
    }
}
