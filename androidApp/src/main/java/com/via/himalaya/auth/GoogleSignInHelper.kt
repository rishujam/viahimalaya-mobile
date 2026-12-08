package com.via.himalaya.auth

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.via.himalaya.util.Constants

/**
 * Drives the Android Credential Manager to obtain a Google ID token, for the
 * "Continue with Google" button.
 *
 * It asks with [GetSignInWithGoogleOption], Google's request for a sign-in
 * button: it always opens Google's own account screen. It used to ask with
 * GetGoogleIdOption, which is meant for an automatic prompt and which Google
 * rations: after a user closes it a few times it is blocked for a while, and the
 * button then failed in seconds or spun with nothing on screen (a Samsung user,
 * 2026-12-08).
 *
 * The returned token is platform-agnostic and is handed to the shared
 * [com.via.himalaya.domain.repo.AuthRepository] to complete the Firebase sign-in.
 *
 * @throws androidx.credentials.exceptions.GetCredentialException if the user
 *   cancels or no Google credential is available.
 */
suspend fun getGoogleIdToken(context: Context): String {
    val credentialManager = CredentialManager.create(context)

    val signInOption = GetSignInWithGoogleOption.Builder(Constants.GOOGLE_WEB_CLIENT_ID).build()

    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    val response = credentialManager.getCredential(context, request)
    val credential = response.credential

    if (credential is CustomCredential &&
        credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
    ) {
        return GoogleIdTokenCredential.createFrom(credential.data).idToken
    }

    throw IllegalStateException("Unexpected credential type: ${credential.type}")
}
