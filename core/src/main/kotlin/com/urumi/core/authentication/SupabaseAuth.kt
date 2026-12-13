package com.urumi.core.authentication

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.urumi.core.networking.Http
import com.urumi.core.networking.urlEncode
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

class AuthException(message: String, val sessionInvalid: Boolean = false) : Exception(message)

data class Session(
    val accessToken: String = "",
    val refreshToken: String = "",
    /** Epoch seconds. */
    val expiresAt: Long = 0,
    val email: String = "",
    val verified: Boolean = false,
)

object AuthConfig {
    /** Returns a reason the configuration cannot be used, or null when it is fine. */
    fun problem(url: String, anonKey: String): String? {
        if (url.isBlank() || anonKey.isBlank()) return "SUPABASE_URL and SUPABASE_ANON_KEY were not set when this APK was built."
        if (!url.startsWith("https://")) return "SUPABASE_URL must start with https://"
        if (isSecretKey(anonKey)) return "A secret/service-role key was supplied. Use the anon (publishable) key."
        return null
    }

    fun isSecretKey(key: String): Boolean {
        if (key.startsWith("sb_secret_")) return true
        val payload = key.split('.').getOrNull(1) ?: return false
        return runCatching {
            String(Base64.getUrlDecoder().decode(payload)).contains(Regex("\"role\"\\s*:\\s*\"service_role\""))
        }.getOrDefault(false)
    }
}

/** PKCE keeps a link opened on the phone from signing in anyone but the person who asked for it. */
object Pkce {
    fun verifier(): String = encode(ByteArray(48).also { SecureRandom().nextBytes(it) })
    fun challenge(verifier: String): String = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    private fun encode(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

/** The Supabase Auth (GoTrue) REST endpoints. No other Supabase service is used. */
class SupabaseAuth(
    private val http: Http,
    baseUrl: String,
    private val anonKey: String,
    private val redirect: String = "urumi://auth-callback",
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val base = baseUrl.trimEnd('/') + "/auth/v1"

    /** Returns a session when email confirmation is disabled, otherwise null. */
    fun signUp(email: String, password: String, challenge: String): Session? {
        val json = call("POST", "/signup?redirect_to=${urlEncode(redirect)}", body(
            "email" to email, "password" to password, "code_challenge" to challenge, "code_challenge_method" to "s256",
        ))
        return if (json.has("access_token")) session(json) else null
    }

    fun signIn(email: String, password: String): Session =
        session(call("POST", "/token?grant_type=password", body("email" to email, "password" to password)))

    fun exchangeCode(code: String, verifier: String): Session =
        session(call("POST", "/token?grant_type=pkce", body("auth_code" to code, "code_verifier" to verifier)))

    fun refresh(refreshToken: String): Session =
        session(call("POST", "/token?grant_type=refresh_token", body("refresh_token" to refreshToken)))

    fun recover(email: String, challenge: String) {
        call("POST", "/recover?redirect_to=${urlEncode(redirect)}", body(
            "email" to email, "code_challenge" to challenge, "code_challenge_method" to "s256",
        ))
    }

    fun resendConfirmation(email: String) {
        call("POST", "/resend?redirect_to=${urlEncode(redirect)}", body("type" to "signup", "email" to email))
    }

    fun updatePassword(session: Session, password: String) {
        call("PUT", "/user", body("password" to password), session.accessToken)
    }

    fun signOut(session: Session) {
        call("POST", "/logout?scope=local", null, session.accessToken)
    }

    private fun body(vararg pairs: Pair<String, String>) = Gson().toJson(mapOf(*pairs))

    private fun call(method: String, path: String, body: String?, token: String? = null): JsonObject {
        val headers = mutableMapOf("apikey" to anonKey)
        if (token != null) headers["Authorization"] = "Bearer $token"
        val response = http.send(method, base + path, headers, body)
        val json = runCatching { JsonParser.parseString(response.body).asJsonObject }.getOrDefault(JsonObject())
        if (!response.ok) {
            val message = listOf("error_description", "msg", "message", "error")
                .firstNotNullOfOrNull { key -> json.get(key)?.takeIf { it.isJsonPrimitive }?.asString }
                ?: "Authentication failed (HTTP ${response.code})"
            // Only a definite rejection ends the session; server or rate-limit errors do not.
            throw AuthException(message, sessionInvalid = response.code in listOf(400, 401, 403))
        }
        return json
    }

    private fun session(json: JsonObject): Session {
        fun text(o: JsonObject, key: String) = o.get(key)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val user = json.get("user")?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val access = text(json, "access_token")
        if (access.isEmpty()) throw AuthException("The server did not return a session")
        return Session(
            accessToken = access,
            refreshToken = text(json, "refresh_token"),
            expiresAt = now() + (json.get("expires_in")?.asLong ?: 3600),
            email = text(user, "email"),
            verified = text(user, "email_confirmed_at").isNotEmpty() || text(user, "confirmed_at").isNotEmpty(),
        )
    }
}
