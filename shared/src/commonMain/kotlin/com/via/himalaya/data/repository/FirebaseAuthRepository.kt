package com.via.himalaya.data.repository

import com.via.himalaya.data.local.UserPreferences
import com.via.himalaya.domain.Tracker
import com.via.himalaya.domain.model.UserProfile
import com.via.himalaya.domain.repo.AuthRepository
import com.via.himalaya.util.Constants
import com.via.himalaya.util.Result
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.auth.FirebaseUser
import dev.gitlive.firebase.auth.AuthCredential
import dev.gitlive.firebase.auth.FirebaseAuthUserCollisionException
import dev.gitlive.firebase.auth.GoogleAuthProvider
import dev.gitlive.firebase.auth.OAuthProvider

/**
 * Firebase-backed [AuthRepository] using the GitLive multiplatform SDK, so the
 * same implementation runs on Android and iOS.
 */
class FirebaseAuthRepository(
    private val auth: FirebaseAuth,
    private val userPreferences: UserPreferences,
    private val tracker: Tracker
) : AuthRepository {

    override suspend fun signInWithGoogle(idToken: String, accessToken: String?): Result<UserProfile> =
        signIn("google", GoogleAuthProvider.credential(idToken = idToken, accessToken = accessToken))

    override suspend fun signInWithApple(idToken: String, rawNonce: String, fullName: String?): Result<UserProfile> =
        signIn(
            "apple",
            OAuthProvider.credential(providerId = "apple.com", accessToken = null, idToken = idToken, rawNonce = rawNonce)
        ) { user ->
            // Apple shares the name once, on the first sign-in, and Firebase does
            // not keep it: saved here, it is the profile's name from then on.
            val name = fullName?.trim().orEmpty()
            if (name.isNotEmpty() && user.displayName.isNullOrBlank()) {
                runCatching { user.updateProfile(displayName = name) }
            }
        }

    /**
     * The Firebase half of every sign-in. [provider] ("google", "apple") goes to
     * GA4 with a failure; [afterSignIn] runs on the new user before it is read.
     */
    private suspend fun signIn(
        provider: String,
        credential: AuthCredential,
        afterSignIn: suspend (FirebaseUser) -> Unit = {}
    ): Result<UserProfile> {
        return try {
            val user = auth.signInWithCredential(credential).user
            if (user == null) {
                tracker.track(
                    Constants.Events.SIGN_IN_FAILED,
                    mapOf("step" to "firebase", "provider" to provider, "error" to "NoUser", "message" to "no user returned")
                )
                return Result.Error("Sign-in returned no user.", -1)
            }
            afterSignIn(user)
            tracker.setUser(user.uid)
            Result.Success(user.toUserProfile())
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            tracker.track(
                Constants.Events.SIGN_IN_FAILED,
                mapOf(
                    "step" to "firebase",
                    "provider" to provider,
                    "error" to (e::class.simpleName ?: "Exception"),
                    "message" to e.message.orEmpty().take(100)
                )
            )
            // One account per email (Firebase's default): an email that signed in
            // with Google cannot also sign in with Apple, and the other way round.
            val message = if (e is FirebaseAuthUserCollisionException) {
                if (provider == "apple") "This email already uses Google sign-in. Please continue with Google."
                else "This email already uses Sign in with Apple. Please sign in with Apple."
            } else e.message ?: "Sign-in failed."
            Result.Error(message, -1)
        }
    }

    override suspend fun signOut() {
        auth.signOut()
        tracker.setUser(null)
    }

    override suspend fun deleteAccountWithGoogle(idToken: String, accessToken: String?): Result<Unit> =
        deleteAccount("google", GoogleAuthProvider.credential(idToken = idToken, accessToken = accessToken))

    override suspend fun deleteAccountWithApple(idToken: String, rawNonce: String): Result<Unit> =
        deleteAccount(
            "apple",
            OAuthProvider.credential(providerId = "apple.com", accessToken = null, idToken = idToken, rawNonce = rawNonce)
        )

    private suspend fun deleteAccount(provider: String, credential: AuthCredential): Result<Unit> {
        val user = auth.currentUser ?: return Result.Error("You're not signed in.", -1)
        return try {
            user.reauthenticate(credential)
            user.delete()
            tracker.track(Constants.Events.ACCOUNT_DELETED, mapOf("provider" to provider))
            tracker.setUser(null)
            Result.Success(Unit)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            tracker.track(
                Constants.Events.ACCOUNT_DELETE_FAILED,
                mapOf(
                    "step" to "firebase",
                    "provider" to provider,
                    "error" to (e::class.simpleName ?: "Exception"),
                    "message" to e.message.orEmpty().take(100)
                )
            )
            // Confirmed with another account than the one signed in (Firebase's
            // user-mismatch, 17024; the SDK has no exception class for it).
            val text = e.message.orEmpty()
            val mismatch = text.contains("17024") || text.contains("mismatch", ignoreCase = true) ||
                text.contains("does not correspond", ignoreCase = true)
            val message = if (mismatch) "Please confirm with the account you're signed in with."
            else "Couldn't delete your account: ${text.ifBlank { "unknown error" }}"
            Result.Error(message, -1)
        }
    }

    /**
     * Firebase decides whether anyone is signed in, not our preferences.
     *
     * This is still a local read - Firebase restores the session from disk at
     * startup - so it works with no internet. Preferences were the wrong source
     * of truth: they survive a session being revoked or signed out on another
     * device, which left the app looking signed in while every call failed.
     * They stay on as a fallback for the display fields only.
     *
     * It has to stay a local read, because it runs on every cold start - from
     * Application.onCreate and from AuthViewModel - and offline is the app's
     * normal condition on the trail. Do not fetch an ID token here: it used to,
     * and `getIdToken(false)` only returns the cached token while it is valid
     * (an hour). Once it has expired Firebase needs the network, and with none
     * it throws, which crashed the app on launch.
     */
    override suspend fun getCurrentUser(): UserProfile? {
        val user = auth.currentUser ?: return null
        return UserProfile(
            uid = user.uid,
            email = user.email.orEmpty(),
            name = user.displayName,
            photoUrl = user.photoURL.orEmpty()
        )
    }

    /**
     * `false` means "use the cached token unless it is about to expire", so this
     * costs nothing while the token is fresh. Forcing a refresh would put a
     * network round trip in front of every API call.
     *
     * Once the token has expired (an hour) this needs the network, and with none
     * it throws. Nothing calls it yet; the first caller must handle that, and must
     * not run it on a startup path (see [getCurrentUser]).
     */
    override suspend fun getIdToken(): String? = auth.currentUser?.getIdToken(false)
}

private fun FirebaseUser.toUserProfile(): UserProfile = UserProfile(
    uid = uid,
    email = email.orEmpty(),
    name = displayName.orEmpty(),
    photoUrl = photoURL.orEmpty()
)
