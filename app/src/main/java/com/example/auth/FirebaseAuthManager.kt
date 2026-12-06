package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.example.model.UserProfile
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

sealed interface AuthState {
    data object Loading : AuthState
    data class Authenticated(val user: FirebaseUser) : AuthState
    data object Unauthenticated : AuthState
    data class Error(val message: String) : AuthState
}

tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Strict Firebase Authentication Manager backed exclusively by real Google Sign-In
 * via Jetpack Credential Manager (`GetSignInWithGoogleOption`).
 * - Starts in `AuthState.Loading` until FirebaseAuth resolves the real persisted session.
 * - Never auto-enters as a guest or falls back to local unverified accounts.
 */
class FirebaseAuthManager(private val context: Context) {

    @Volatile
    var latestGoogleProfile: UserProfile? = null
        private set

    val firebaseAuth: FirebaseAuth? = try {
        FirebaseAuth.getInstance()
    } catch (e: Exception) {
        Log.w(TAG, "FirebaseAuth not available: ${e.message}")
        null
    }

    private val credentialManager: CredentialManager? = try {
        CredentialManager.create(context)
    } catch (e: Exception) {
        Log.w(TAG, "CredentialManager not available: ${e.message}")
        null
    }

    // Start in Loading so startup cleanly verifies the real Firebase Auth session before routing
    private val _authState = MutableStateFlow<AuthState>(AuthState.Loading)
    val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        val auth = firebaseAuth
        if (auth == null) {
            _authState.value = AuthState.Unauthenticated
        } else {
            try {
                auth.addAuthStateListener { firebase ->
                    val user = firebase.currentUser
                    _authState.value = if (user != null) {
                        AuthState.Authenticated(user)
                    } else {
                        AuthState.Unauthenticated
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error attaching AuthStateListener", e)
                _authState.value = if (auth.currentUser != null) {
                    AuthState.Authenticated(auth.currentUser!!)
                } else {
                    AuthState.Unauthenticated
                }
            }
        }
    }

    val currentUser: FirebaseUser?
        get() = firebaseAuth?.currentUser

    /**
     * Upgrades small Google profile thumbnail URLs (=s96-c) to crisp HD (=s400-c).
     */
    fun upgradeGoogleAvatarUrl(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim()
        return if (trimmed.contains("googleusercontent.com")) {
            trimmed.replace(Regex("=s\\d+-c$"), "=s400-c")
                .replace(Regex("/s\\d+-c/"), "/s400-c/")
        } else {
            trimmed
        }
    }

    fun getUserProfile(): UserProfile {
        val user = firebaseAuth?.currentUser
        return if (user != null) {
            val email = user.email?.ifBlank { null } ?: "user@google.com"
            val name = user.displayName?.ifBlank { null }
                ?: email.substringBefore("@").replaceFirstChar { it.uppercase() }
            val isGoogle = user.providerData.any { it.providerId == GoogleAuthProvider.PROVIDER_ID }
            UserProfile(
                id = user.uid,
                displayName = name,
                email = email,
                avatarUri = upgradeGoogleAvatarUrl(user.photoUrl?.toString()),
                isSignedIn = true,
                isGoogleUser = isGoogle || user.photoUrl != null,
                hasCompletedOnboarding = true
            )
        } else {
            UserProfile(
                id = "",
                displayName = "Tunify",
                email = "",
                avatarUri = null,
                isSignedIn = false,
                isGoogleUser = false,
                hasCompletedOnboarding = false
            )
        }
    }

    fun getServerClientId(): String? {
        return try {
            val id = context.getString(R.string.default_web_client_id)
            if (id.isNotBlank()) id else null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Executes REAL interactive Google Sign-In using Jetpack Credential Manager
     * (`GetSignInWithGoogleOption`) + Firebase Authentication.
     */
    suspend fun signInWithGoogle(activityContext: Context): Result<UserProfile> {
        _authState.value = AuthState.Loading
        val serverClientId = getServerClientId()
        if (serverClientId.isNullOrBlank()) {
            val msg = "إعدادات Google Sign-In غير مكتملة (default_web_client_id)"
            _authState.value = AuthState.Error(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val auth = firebaseAuth
        if (auth == null) {
            val msg = "خدمة Firebase Auth غير متاحة حالياً"
            _authState.value = AuthState.Error(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val cm = try {
            CredentialManager.create(activityContext)
        } catch (_: Exception) {
            credentialManager
        }
        if (cm == null) {
            val msg = "خدمة Credential Manager غير متاحة على هذا الجهاز"
            _authState.value = AuthState.Error(msg)
            return Result.failure(IllegalStateException(msg))
        }

        return try {
            val signInWithGoogleOption = GetSignInWithGoogleOption.Builder(
                serverClientId = serverClientId
            ).build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(signInWithGoogleOption)
                .build()

            val targetContext = activityContext.findActivity() ?: activityContext
            val result = cm.getCredential(
                context = targetContext,
                request = request
            )

            handleGoogleCredential(result.credential, auth)
        } catch (e: GetCredentialCancellationException) {
            Log.w(TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            _authState.value = AuthState.Unauthenticated
            Result.failure(e)
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google credentials available: ${e.message}", e)
            val msg = "لم يتم العثور على حساب Google نشط على الجهاز. أضف حساب Google من إعدادات الهاتف ثم حاول مرة أخرى."
            _authState.value = AuthState.Error(msg)
            Result.failure(e)
        } catch (e: GetCredentialException) {
            Log.e(TAG, "Google CredentialManager failed: ${e.type} - ${e.message}", e)
            val msg = "تعذر تسجيل الدخول عبر Google: ${e.localizedMessage ?: "تأكد من تفعيل خدمات Google Play واتصال الإنترنت"}"
            _authState.value = AuthState.Error(msg)
            Result.failure(e)
        } catch (e: Exception) {
            Log.e(TAG, "Google Sign-In unexpected error", e)
            val msg = "تعذر إتمام تسجيل الدخول عبر Google: ${e.localizedMessage ?: "حاول مرة أخرى"}"
            _authState.value = AuthState.Error(msg)
            Result.failure(e)
        }
    }

    private suspend fun handleGoogleCredential(
        credential: androidx.credentials.Credential,
        auth: FirebaseAuth
    ): Result<UserProfile> {
        val googleCred = if (credential is CustomCredential &&
            (credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL ||
                credential.type.contains("GOOGLE_ID_TOKEN", ignoreCase = true))
        ) {
            try {
                GoogleIdTokenCredential.createFrom(credential.data)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to parse GoogleIdTokenCredential: ${e.message}", e)
                null
            }
        } else {
            null
        }

        if (googleCred == null || googleCred.idToken.isBlank()) {
            val msg = "تعذر التحقق من بيانات حساب Google. يرجى المحاولة مرة أخرى."
            _authState.value = AuthState.Error(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val credEmail = googleCred.id.trim()
        val credDisplayName = listOfNotNull(
            googleCred.displayName?.trim()?.takeIf { it.isNotBlank() },
            listOfNotNull(googleCred.givenName?.trim(), googleCred.familyName?.trim())
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .takeIf { it.isNotBlank() }
        ).firstOrNull()
        val credAvatar = upgradeGoogleAvatarUrl(googleCred.profilePictureUri?.toString())

        val firebaseCredential = GoogleAuthProvider.getCredential(googleCred.idToken, null)
        val authResult = auth.signInWithCredential(firebaseCredential).await()
        val firebaseUser = authResult.user ?: auth.currentUser

        if (firebaseUser == null) {
            val msg = "تعذر إنشاء جلسة Firebase للحساب. يرجى المحاولة مرة أخرى."
            _authState.value = AuthState.Error(msg)
            return Result.failure(IllegalStateException(msg))
        }

        val resolvedEmail = firebaseUser.email?.takeIf { it.isNotBlank() }
            ?: credEmail.ifBlank { "user@google.com" }
        val resolvedName = credDisplayName
            ?: firebaseUser.displayName?.takeIf { it.isNotBlank() }
            ?: resolvedEmail.substringBefore("@").replaceFirstChar { it.uppercase() }
        val resolvedAvatar = credAvatar
            ?: upgradeGoogleAvatarUrl(firebaseUser.photoUrl?.toString())

        val finalProfile = UserProfile(
            id = firebaseUser.uid,
            displayName = resolvedName,
            email = resolvedEmail,
            avatarUri = resolvedAvatar,
            isSignedIn = true,
            isGoogleUser = true,
            hasCompletedOnboarding = true
        )
        latestGoogleProfile = finalProfile
        _authState.value = AuthState.Authenticated(firebaseUser)
        return Result.success(finalProfile)
    }

    /**
     * Signs out from Firebase and clears Android Credential Manager state cleanly.
     */
    suspend fun signOut() {
        withContext(NonCancellable) {
            try {
                credentialManager?.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(TAG, "Error clearing credential state", e)
            } finally {
                try {
                    firebaseAuth?.signOut()
                } catch (e: Exception) {
                    Log.w(TAG, "Error signing out of Firebase", e)
                }
                latestGoogleProfile = null
                _authState.value = AuthState.Unauthenticated
            }
        }
    }

    fun clearError() {
        if (_authState.value is AuthState.Error) {
            _authState.value = if (firebaseAuth?.currentUser != null) {
                AuthState.Authenticated(firebaseAuth.currentUser!!)
            } else {
                AuthState.Unauthenticated
            }
        }
    }

    companion object {
        private const val TAG = "FirebaseAuthManager"
    }
}
