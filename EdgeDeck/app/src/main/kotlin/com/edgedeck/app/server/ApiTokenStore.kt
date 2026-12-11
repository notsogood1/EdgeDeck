package com.edgedeck.app.server

import android.content.Context
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Keeps only a SHA-256 verifier in private app preferences. The generated bearer token is shown once
 * by Settings; EdgeDeck cannot read it back later. Android app sandboxing and allowBackup=false
 * keep the verifier out of ordinary app backups.
 */
class ApiTokenStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    fun hasToken(): Boolean = !preferences.getString(KEY_HASH, null).isNullOrBlank()

    @Synchronized
    fun createToken(): String {
        val bytes = ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        check(preferences.edit().putString(KEY_HASH, sha256(token)).commit()) {
            "Could not store the API-key verifier."
        }
        return token
    }

    @Synchronized
    fun revoke() {
        preferences.edit().remove(KEY_HASH).commit()
    }

    fun verify(candidate: String): Boolean {
        if (candidate.length !in MIN_TOKEN_CHARS..MAX_TOKEN_CHARS) return false
        val stored = preferences.getString(KEY_HASH, null) ?: return false
        val actual = sha256(candidate)
        return MessageDigest.isEqual(stored.toByteArray(Charsets.US_ASCII), actual.toByteArray(Charsets.US_ASCII))
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private companion object {
        const val PREFERENCES = "openai_api_auth"
        const val KEY_HASH = "bearer_sha256"
        const val TOKEN_BYTES = 32
        const val MIN_TOKEN_CHARS = 40
        const val MAX_TOKEN_CHARS = 64
    }
}
