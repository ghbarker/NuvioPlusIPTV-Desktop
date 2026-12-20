// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/commonMain/kotlin/com/nuvio/app/core/auth/PlatformAccountSession.kt
package com.nuvio.app.core.auth

import io.github.jan.supabase.auth.AuthConfig

internal expect object PlatformAccountSession {
    fun configure(config: AuthConfig, backendUrl: String)
    suspend fun remember(userId: String, email: String?): String?
    suspend fun blockedSignInNotice(): String?
    fun hasSavedAccount(): Boolean
    suspend fun sessionLostNotice(): String?
    fun preserveOnSessionLoss(): Boolean
    suspend fun signOutRemotely()
    fun finishSignOut()
}
