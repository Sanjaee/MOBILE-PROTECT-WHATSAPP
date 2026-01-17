package com.example.myapplication.data.websocket

import android.util.Log
import com.example.myapplication.data.preferences.PreferencesManager
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit

data class WebSocketMessage(
    val type: String,
    val message: String? = null
)

class WebSocketManager(
    private val preferencesManager: PreferencesManager
) {
    private var webSocket: WebSocket? = null
    private var client: OkHttpClient? = null
    
    private val _connectionState = MutableStateFlow(false)
    val connectionState: StateFlow<Boolean> = _connectionState
    
    private val _logoutNotification = MutableStateFlow<Boolean>(false)
    val logoutNotification: StateFlow<Boolean> = _logoutNotification
    
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    
    private val TAG = "WebSocketManager"
    
    companion object {
        private const val WS_BASE_URL = "ws://192.168.194.248:5000/api/v1/ws"
        // For local development, use: ws://10.0.2.2:5000/api/v1/ws (emulator) or ws://YOUR_IP:5000/api/v1/ws (real device)
    }
    
    fun connect() {
        if (webSocket != null && _connectionState.value) {
            Log.d(TAG, "WebSocket already connected")
            return
        }
        
        scope.launch {
            try {
                val accessToken = preferencesManager.accessToken.first()
                
                if (accessToken.isNullOrBlank()) {
                    Log.e(TAG, "Cannot connect: Access token is null or empty")
                    return@launch
                }
                
                // Extract user ID from token (simplified - in production, decode JWT to get user ID)
                // For now, we'll use a placeholder approach
                // You might need to decode JWT or get user ID from another source
                val userId = extractUserIdFromToken(accessToken)
                
                if (userId.isNullOrBlank()) {
                    Log.e(TAG, "Cannot connect: User ID is null or empty")
                    return@launch
                }
                
                // Build WebSocket URL with user ID and token
                val wsUrl = "$WS_BASE_URL?user_id=$userId"
                
                Log.d(TAG, "Attempting to connect WebSocket: $wsUrl")
                Log.d(TAG, "User ID: $userId")
                
                client = OkHttpClient.Builder()
                    .connectTimeout(30, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .writeTimeout(30, TimeUnit.SECONDS)
                    .build()
                
                val request = Request.Builder()
                    .url(wsUrl)
                    .addHeader("Authorization", "Bearer $accessToken")
                    .build()
                
                Log.d(TAG, "Creating WebSocket connection...")
                webSocket = client?.newWebSocket(request, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        Log.d(TAG, "WebSocket connected")
                        _connectionState.value = true
                    }
                    
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        Log.d(TAG, "WebSocket message received: $text")
                        handleMessage(text)
                    }
                    
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        Log.d(TAG, "WebSocket message received (bytes): ${bytes.utf8()}")
                        handleMessage(bytes.utf8())
                    }
                    
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        Log.d(TAG, "WebSocket closing: $code - $reason")
                        _connectionState.value = false
                    }
                    
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        Log.d(TAG, "WebSocket closed: $code - $reason")
                        _connectionState.value = false
                    }
                    
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        Log.e(TAG, "WebSocket failure: ${t.message}", t)
                        _connectionState.value = false
                        // Attempt to reconnect after delay
                        scope.launch {
                            kotlinx.coroutines.delay(5000)
                            if (!_connectionState.value) {
                                connect()
                            }
                        }
                    }
                })
            } catch (e: Exception) {
                Log.e(TAG, "Error connecting WebSocket: ${e.message}", e)
                _connectionState.value = false
            }
        }
    }
    
    private fun handleMessage(message: String) {
        try {
            val gson = Gson()
            val wsMessage = gson.fromJson(message, WebSocketMessage::class.java)
            
            when (wsMessage.type) {
                "logout" -> {
                    Log.d(TAG, "Logout notification received: ${wsMessage.message}")
                    _logoutNotification.value = true
                }
                "pong" -> {
                    Log.d(TAG, "Pong received")
                }
                else -> {
                    Log.d(TAG, "Unknown message type: ${wsMessage.type}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing WebSocket message: ${e.message}", e)
        }
    }
    
    fun disconnect() {
        webSocket?.close(1000, "Client disconnecting")
        webSocket = null
        client = null
        _connectionState.value = false
        _logoutNotification.value = false
        Log.d(TAG, "WebSocket disconnected")
    }
    
    fun sendPing() {
        if (_connectionState.value && webSocket != null) {
            val pingMessage = """{"type":"ping"}"""
            webSocket?.send(pingMessage)
        }
    }
    
    fun resetLogoutNotification() {
        _logoutNotification.value = false
    }
    
    // Extract user ID from JWT token (simplified - decode JWT payload)
    // In production, use a proper JWT decoder library
    private fun extractUserIdFromToken(token: String): String? {
        return try {
            // JWT format: header.payload.signature
            val parts = token.split(".")
            if (parts.size != 3) {
                return null
            }
            
            // Decode payload (base64url)
            val payload = parts[1]
            val decodedBytes = android.util.Base64.decode(
                payload.replace('-', '+').replace('_', '/'),
                android.util.Base64.URL_SAFE
            )
            val decodedString = String(decodedBytes)
            
            // Parse JSON to get userId (backend uses camelCase: "userId" not "user_id")
            val gson = Gson()
            val jsonObject = gson.fromJson(decodedString, Map::class.java)
            // Try both userId (camelCase) and user_id (snake_case) for compatibility
            (jsonObject["userId"] as? String) ?: (jsonObject["user_id"] as? String)
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting user ID from token: ${e.message}", e)
            null
        }
    }
}
