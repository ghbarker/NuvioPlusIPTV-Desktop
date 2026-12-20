// Adapted from tacodong/NuvioPlusIPTV-Desktop and contributors (GPL-3.0).
// https://github.com/tacodong/NuvioPlusIPTV-Desktop/blob/a7646b2e815f5c83e6dc7c66c2ca90ce1122cec9/composeApp/src/androidMain/kotlin/com/nuvio/app/core/auth/PlatformAccountSession.android.kt
package com.nuvio.app.core.auth

import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.core.storage.LocalAccountDataCleaner
import io.github.jan.supabase.auth.AuthConfig
import io.github.jan.supabase.auth.auth

internal actual object PlatformAccountSession {
    actual fun configure(config: AuthConfig, backendUrl: String) = Unit
    actual suspend fun remember(userId: String, email: String?): String? = null
    actual suspend fun blockedSignInNotice(): String? = null
    actual fun hasSavedAccount(): Boolean = false
    actual suspend fun sessionLostNotice(): String? = null
    actual fun preserveOnSessionLoss(): Boolean = false
    actual suspend fun signOutRemotely() = SupabaseProvider.client.auth.signOut()
    actual fun finishSignOut() = LocalAccountDataCleaner.wipe()
}
