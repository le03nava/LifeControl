package com.lifecontrol.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.lifecontrol.android.data.LoginRepository
import com.lifecontrol.android.data.Session
import kotlinx.coroutines.launch

private sealed interface LoginState {
    data object Idle : LoginState
    data object Loading : LoginState
    data class Failed(val message: String) : LoginState
    data class Success(val session: Session) : LoginState
}

@Composable
fun LoginScreen(repository: LoginRepository? = null, onSignedIn: (Session) -> Unit = {}) {
    val repo = remember { repository ?: LoginRepository.create() }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<LoginState>(LoginState.Idle) }
    val scope = rememberCoroutineScope()

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("LifeControl POS", style = MaterialTheme.typography.headlineMedium)
        Text("Spike · password grant", style = MaterialTheme.typography.titleSmall)
        Text(
            "Spike path only (S3): the public client's password grant. PKCE is a later phase.",
            style = MaterialTheme.typography.bodySmall,
        )

        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text("Username") },
            singleLine = true,
        )
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
        )

        Button(
            enabled = state !is LoginState.Loading && username.isNotBlank() && password.isNotBlank(),
            onClick = {
                state = LoginState.Loading
                scope.launch {
                    state = repo.login(username, password).fold(
                        onSuccess = { LoginState.Success(it) },
                        onFailure = { LoginState.Failed(it.message ?: "the token request failed") },
                    )
                    (state as? LoginState.Success)?.let { signedIn -> onSignedIn(signedIn.session) }
                }
            },
        ) {
            Text(if (state is LoginState.Loading) "Signing in…" else "Sign in")
        }

        when (val current = state) {
            is LoginState.Failed -> Text(current.message, color = MaterialTheme.colorScheme.error)
            // The claims the token carries are shown by the scanner, which is where they are now read
            // for something: the store the search runs inside (`StoreSelector`).
            else -> Unit
        }
    }
}
