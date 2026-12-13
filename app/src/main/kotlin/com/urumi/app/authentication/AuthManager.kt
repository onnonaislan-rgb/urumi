package com.urumi.app.authentication

import android.net.Uri
import com.google.gson.Gson
import com.urumi.app.storage.SecretStore
import com.urumi.core.authentication.AuthConfig
import com.urumi.core.authentication.AuthException
import com.urumi.core.authentication.Pkce
import com.urumi.core.authentication.Session
import com.urumi.core.authentication.SupabaseAuth
import com.urumi.core.networking.UrlHttp
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AuthState(
    val ready: Boolean = false,
    val session: Session? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    /** True after a password reset link was opened. */
    val recovery: Boolean = false,
)

class AuthManager(url: String, anonKey: String, private val secrets: SecretStore, private val scope: CoroutineScope) {
    val configProblem: String? = AuthConfig.problem(url, anonKey)
    private val api = if (configProblem == null) SupabaseAuth(UrlHttp(), url, anonKey) else null

    /** Without Supabase settings in the build there is nothing to sign in to. */
    val required: Boolean get() = api != null

    private val flow = MutableStateFlow(AuthState())
    val state: StateFlow<AuthState> = flow.asStateFlow()

    init {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { Gson().fromJson(secrets.get(SESSION), Session::class.java) }.getOrNull()
            }
            flow.update { it.copy(ready = true, session = saved) }
            refresh()
        }
    }

    fun signIn(email: String, password: String) = action { api ->
        save(api.signIn(email.trim(), password))
    }

    fun signUp(email: String, password: String) = action { api ->
        val session = api.signUp(email.trim(), password, newChallenge("signup"))
        if (session != null) save(session)
        else flow.update { it.copy(info = "Check your email and open the verification link on this phone.") }
    }

    fun recover(email: String) = action { api ->
        api.recover(email.trim(), newChallenge("recovery"))
        flow.update { it.copy(info = "If that account exists, a reset link was sent. Open it on this phone.") }
    }

    fun changePassword(password: String) = action { api ->
        val session = flow.value.session ?: return@action
        api.updatePassword(session, password)
        flow.update { it.copy(recovery = false, info = "Password changed.") }
    }

    fun handleLink(uri: Uri) {
        if (uri.scheme != "urumi") return
        action { api ->
            val code = uri.getQueryParameter("code")
                ?: throw AuthException(uri.getQueryParameter("error_description") ?: "The link is invalid or expired")
            val pending = secrets.get(PENDING)?.split('|')
                ?: throw AuthException("This link was not requested from this phone. Sign in with your password.")
            save(api.exchangeCode(code, pending[1]))
            secrets.put(PENDING, null)
            flow.update { it.copy(recovery = pending[0] == "recovery") }
        }
    }

    fun signOut() {
        val session = flow.value.session
        secrets.put(SESSION, null)
        flow.update { AuthState(ready = true) }
        if (session != null) scope.launch(Dispatchers.IO) { runCatching { api?.signOut(session) } }
    }

    /** Refreshes a nearly expired session. Being offline keeps you signed in. */
    fun refresh() {
        val client = api ?: return
        val session = flow.value.session ?: return
        if (session.expiresAt > System.currentTimeMillis() / 1000 + 300) return
        scope.launch(Dispatchers.IO) {
            try {
                val next = client.refresh(session.refreshToken)
                if (flow.value.session == session) save(next)
            } catch (e: AuthException) {
                if (e.sessionInvalid && flow.value.session == session) {
                    secrets.put(SESSION, null)
                    flow.update { it.copy(session = null, error = "Your session ended. Sign in again.") }
                }
            } catch (e: IOException) {
                // Offline: keep the stored session and try again later.
            }
        }
    }

    private fun save(session: Session) {
        secrets.put(SESSION, Gson().toJson(session))
        flow.update { it.copy(session = session) }
    }

    private fun newChallenge(type: String): String {
        val verifier = Pkce.verifier()
        secrets.put(PENDING, "$type|$verifier")
        return Pkce.challenge(verifier)
    }

    private fun action(block: suspend (SupabaseAuth) -> Unit) {
        val client = api ?: return
        if (flow.value.busy) return
        flow.update { it.copy(busy = true, error = null, info = null) }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block(client) }
            } catch (e: IOException) {
                flow.update { it.copy(error = "No connection to the sign-in service. Check your internet.") }
            } catch (e: Exception) {
                flow.update { it.copy(error = e.message ?: "Authentication failed") }
            } finally {
                flow.update { it.copy(busy = false) }
            }
        }
    }

    private companion object {
        const val SESSION = "session"
        const val PENDING = "pkce"
    }
}
