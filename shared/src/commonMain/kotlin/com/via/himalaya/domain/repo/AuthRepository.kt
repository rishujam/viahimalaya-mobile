package com.via.himalaya.domain.repo

import com.via.himalaya.domain.model.UserProfile
import com.via.himalaya.util.Result

interface AuthRepository {

    /**
     * Exchanges a Google ID token (obtained natively per platform) for a Firebase
     * session and returns the signed-in user.
     */
    /**
     * [accessToken]: iOS's Google Sign-In gives one and Firebase on iOS wants it with
     * the ID token; Android's Credential Manager gives none (null).
     */
    suspend fun signInWithGoogle(idToken: String, accessToken: String? = null): Result<UserProfile>

    /**
     * Sign in with Apple (iOS only): Apple's ID token, the unhashed nonce its
     * request was made with, and the name Apple shares only on the first sign-in
     * (null after that). The same Firebase user comes back as for Google: uid
     * always, email Apple's (a private relay address with "Hide My Email").
     */
    suspend fun signInWithApple(idToken: String, rawNonce: String, fullName: String?): Result<UserProfile>

    suspend fun signOut()

    suspend fun getCurrentUser(): UserProfile?

    /**
     * Firebase ID token for authenticating API calls, or null when signed out.
     *
     * Fetch this per request rather than storing it: it expires after an hour,
     * so a copy kept in preferences is stale almost immediately. Firebase keeps
     * a long-lived refresh token on disk and mints a new one when needed.
     */
    suspend fun getIdToken(): String?
}
