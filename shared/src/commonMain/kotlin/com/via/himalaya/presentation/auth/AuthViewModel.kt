package com.via.himalaya.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.model.UserProfile
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.util.Constants
import com.via.himalaya.util.Result
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class AuthViewModel(
    private val authRepository: AuthRepository,
    private val tracker: Tracker
) : ViewModel() {

    private val _state = MutableStateFlow(ProfileScreenUIState())
    val state: StateFlow<ProfileScreenUIState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val user = authRepository.getCurrentUser()
            user?.let {
                _state.update {
                    it.copy(
                        initialAuthCheckRunning = false,
                        userProfile = user
                    )
                }
            } ?: run {
                _state.update {
                    it.copy(
                        initialAuthCheckRunning = false
                    )
                }
            }
        }
    }

    fun startLoading() = viewModelScope.launch {
        _state.update {
            it.copy(isLoading = true)
        }
    }

    /**
     * Called with the Google ID token retrieved by the platform sign-in UI, and on iOS
     * the access token that comes with it (Android has none).
     */
    fun onGoogleIdToken(idToken: String, accessToken: String? = null) =
        finishSignIn { authRepository.signInWithGoogle(idToken, accessToken) }

    /**
     * Called with what Apple's sign-in sheet returned (iOS): its ID token, the
     * unhashed nonce, and the name, which Apple sends on the first sign-in only.
     */
    fun onAppleIdToken(idToken: String, rawNonce: String, fullName: String?) =
        finishSignIn { authRepository.signInWithApple(idToken, rawNonce, fullName) }

    private fun finishSignIn(signIn: suspend () -> Result<UserProfile>) = viewModelScope.launch {
        _state.update { it.copy(isLoading = true) }
        when (val result = signIn()) {
            is Result.Success -> {
                _state.update { it.copy(isLoading = false, userProfile = result.data) }
            }
            is Result.Error -> {
                // sign_in_failed is sent by the repository, which has the exception
                println("AuthViewModel: Sign-in failed: ${result.message}")
                _state.update {
                    it.copy(isLoading = false, errorMessage = "Sign-in failed: ${result.message}")
                }
            }
            is Result.Loading -> _state.update { it.copy(isLoading = true) }
        }
    }

    /**
     * A failure on the platform side, before there is a token: the Google account
     * screen failed or was closed. Sent to GA4 as sign_in_failed (step google)
     * and shown to the user.
     *
     * @param error the exception's class, e.g. NoCredentialException
     * @param cancelled the user closed the account screen
     */
    fun onSignInFailed(error: String, message: String?, cancelled: Boolean = false, provider: String = "google") {
        println("AuthViewModel: Sign-in failed: $error $message")
        tracker.track(
            Constants.Events.SIGN_IN_FAILED,
            mapOf("step" to provider, "error" to error, "message" to message.orEmpty().take(100))
        )
        val shown = if (cancelled) "Sign-in cancelled." else "Sign-in failed: ${message ?: error}"
        _state.update { it.copy(isLoading = false, errorMessage = shown) }
    }

    /** The sign-in screen went away mid sign-in: stop the spinner, report nothing. */
    fun onSignInCancelledByScreen() {
        _state.update { it.copy(isLoading = false) }
    }

    /** The error has been shown. */
    fun consumeError() {
        _state.update { it.copy(errorMessage = null) }
    }

    /**
     * Deletes the account after the user confirmed with a fresh Google or Apple
     * sign-in (the platform shows that sheet). Success clears the profile, which
     * takes the app back to the sign-in screen.
     */
    fun deleteAccountWithGoogle(idToken: String, accessToken: String? = null) =
        finishDelete { authRepository.deleteAccountWithGoogle(idToken, accessToken) }

    fun deleteAccountWithApple(idToken: String, rawNonce: String) =
        finishDelete { authRepository.deleteAccountWithApple(idToken, rawNonce) }

    private fun finishDelete(delete: suspend () -> Result<Unit>) = viewModelScope.launch {
        _state.update { it.copy(isLoading = true) }
        when (val result = delete()) {
            is Result.Success -> _state.update { it.copy(isLoading = false, userProfile = null) }
            is Result.Error -> _state.update { it.copy(isLoading = false, errorMessage = result.message) }
            is Result.Loading -> Unit
        }
    }

    /**
     * Deletion stopped before Firebase: the confirm sheet failed or was closed.
     * [step] = google | apple. A cancel is neither reported nor shown.
     */
    fun onDeleteStopped(step: String, error: String, message: String?, cancelled: Boolean) {
        if (!cancelled) reportDeleteProblem(step, error, message)
        _state.update {
            it.copy(
                isLoading = false,
                errorMessage = if (cancelled) null else "Couldn't confirm it's you: ${message ?: error}"
            )
        }
    }

    /** A part of deletion failed that does not stop it (step = apple_revoke). */
    fun reportDeleteProblem(step: String, error: String, message: String?) {
        tracker.track(
            Constants.Events.ACCOUNT_DELETE_FAILED,
            mapOf("step" to step, "error" to error, "message" to message.orEmpty().take(100))
        )
    }

    fun signOut() = viewModelScope.launch {
        authRepository.signOut()
        _state.update { it.copy(userProfile = null) }
        println("AuthViewModel: User signed out successfully")
    }
}
