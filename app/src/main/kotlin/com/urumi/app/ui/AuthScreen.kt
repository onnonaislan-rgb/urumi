package com.urumi.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.urumi.app.authentication.AuthManager

@Composable
fun AuthScreen(auth: AuthManager) {
    val state by auth.state.collectAsStateWithLifecycle()
    var register by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    // Passwords are not saved across process death.
    var password by remember { mutableStateOf("") }
    val emailOk = email.contains('@')

    Centered {
        Logo()
        Title(if (state.recovery) "New password" else if (register) "Create account" else "Sign in")
        if (!state.recovery) {
            OutlinedTextField(
                email, { email = it }, Modifier.fillMaxWidth(), label = { Text("Email") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
        }
        PasswordField(password, if (state.recovery) "New password" else "Password") { password = it }
        state.error?.let { ErrorText(it) }
        state.info?.let { Text(it) }
        if (state.busy) CircularProgressIndicator()
        val passwordOk = password.length >= 6
        when {
            state.recovery -> Button({ auth.changePassword(password) }, Modifier.fillMaxWidth(), enabled = passwordOk && !state.busy) {
                Text("Save password")
            }
            else -> {
                Button(
                    { if (register) auth.signUp(email, password) else auth.signIn(email, password) },
                    Modifier.fillMaxWidth(), enabled = emailOk && passwordOk && !state.busy,
                ) { Text(if (register) "Register" else "Sign in") }
                TextButton({ register = !register }) {
                    Text(if (register) "I already have an account" else "Create an account")
                }
                if (!register) {
                    TextButton({ auth.recover(email) }, enabled = emailOk && !state.busy) {
                        Text("Forgot password (enter email first)")
                    }
                }
            }
        }
        Note("Sign-in uses Supabase. Your chats and memories stay on this phone.")
    }
}

@Composable
fun PasswordField(value: String, label: String, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text("$label (6+ characters)") }, singleLine = true,
    visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
)
