package com.via.himalaya.presentation.auth

import com.via.himalaya.domain.model.UserProfile

data class ProfileScreenUIState(
    val isLoading: Boolean = false,
    val userProfile: UserProfile? = null,
    val initialAuthCheckRunning: Boolean = true,
    /** A sign-in error for the screen to show once (a toast), then consumeError(). */
    val errorMessage: String? = null
)
