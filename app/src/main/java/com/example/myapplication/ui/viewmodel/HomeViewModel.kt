package com.example.myapplication.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.myapplication.data.model.TokenExpiredException
import com.example.myapplication.data.model.User
import com.example.myapplication.data.preferences.PreferencesManager
import com.example.myapplication.data.repository.AuthRepository
import com.example.myapplication.data.websocket.WebSocketManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = false,
    val user: User? = null,
    val errorMessage: String? = null,
    val isTokenExpired: Boolean = false,
    val showLogoutDialog: Boolean = false
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = AuthRepository(application)
    private val preferencesManager = PreferencesManager(application)
    private val webSocketManager = WebSocketManager(preferencesManager)
    
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState
    
    init {
        loadUserData()
        setupWebSocket()
    }
    
    private fun setupWebSocket() {
        // Connect to WebSocket after login
        viewModelScope.launch {
            val isLoggedIn = repository.isLoggedIn()
            if (isLoggedIn) {
                android.util.Log.d("HomeViewModel", "Setting up WebSocket connection...")
                webSocketManager.connect()
                
                // Listen for logout notifications - must be set up before connection
                webSocketManager.logoutNotification
                    .onEach { shouldLogout ->
                        android.util.Log.d("HomeViewModel", "Logout notification received: $shouldLogout")
                        if (shouldLogout) {
                            android.util.Log.d("HomeViewModel", "Processing logout notification...")
                            // Show logout dialog first
                            _uiState.value = _uiState.value.copy(showLogoutDialog = true)
                            webSocketManager.disconnect()
                            webSocketManager.resetLogoutNotification()
                        }
                    }
                    .launchIn(viewModelScope)
            } else {
                android.util.Log.d("HomeViewModel", "User not logged in, skipping WebSocket setup")
            }
        }
    }
    
    override fun onCleared() {
        super.onCleared()
        webSocketManager.disconnect()
    }
    
    fun dismissLogoutDialog() {
        _uiState.value = _uiState.value.copy(showLogoutDialog = false, isTokenExpired = true)
    }
    
    fun loadUserData() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true, 
                errorMessage = null,
                isTokenExpired = false,
                showLogoutDialog = false
            )
            
            repository.getCurrentUser().fold(
                onSuccess = { user ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        user = user,
                        errorMessage = null,
                        isTokenExpired = false
                    )
                },
                onFailure = { error ->
                    // Check if it's TokenExpiredException
                    if (error is TokenExpiredException) {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = null, // Don't show error message
                            isTokenExpired = true // Flag untuk redirect ke login
                        )
                    } else {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            errorMessage = error.message ?: "Failed to load user data",
                            isTokenExpired = false
                        )
                    }
                }
            )
        }
    }
}

