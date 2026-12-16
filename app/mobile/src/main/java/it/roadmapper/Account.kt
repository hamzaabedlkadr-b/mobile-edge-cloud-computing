package it.roadmapper

import android.app.Application
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AccountState(
    val configured: Boolean,
    val email: String? = null,
    val pending: Boolean = false,
    val error: String? = null
)

class AccountModel(app: Application) : AndroidViewModel(app) {
    private val auth = FirebaseApp.initializeApp(app)?.let { FirebaseAuth.getInstance(it) }
    private val state = MutableStateFlow(AccountState(auth != null, auth?.currentUser?.email))
    val account = state.asStateFlow()

    fun signIn(email: String, password: String) {
        val client = auth ?: return
        if (state.value.pending || email.isBlank() || password.isBlank()) return
        state.value = AccountState(true, pending = true)
        client.signInWithEmailAndPassword(email.trim(), password).addOnCompleteListener { result ->
            state.value = if (result.isSuccessful) AccountState(true, client.currentUser?.email)
            else AccountState(true, error = "Sign-in failed. Check your connection and account details.")
        }
    }

    fun signOut() {
        auth?.signOut()
        state.value = AccountState(auth != null)
    }
}

@Composable
fun AccountScreen(model: AccountModel) {
    val state by model.account.collectAsStateWithLifecycle()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Account", style = MaterialTheme.typography.headlineSmall)
        when {
            !state.configured -> Text("Firebase is not configured in this build. You can still explore offloading and motion locally.")
            state.email != null -> {
                Text("Signed in as ${state.email}")
                OutlinedButton(onClick = model::signOut) { Text("Sign out") }
            }
            else -> {
                Text("Use an existing project account.")
                OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(),
                    label = { Text("Email") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(),
                    label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = {
                    model.signIn(email, password)
                    password = ""
                }, enabled = email.isNotBlank() && password.isNotBlank() && !state.pending) {
                    Text(if (state.pending) "Signing in…" else "Sign in")
                }
            }
        }

        val scope = rememberCoroutineScope()
        var health by remember { mutableStateOf("") }
        OutlinedButton(enabled = health != "Connecting…", onClick = {
            health = "Connecting…"
            scope.launch {
                health = try {
                    Cloud.health()
                    "Cloud detector online"
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    "Could not verify the cloud detector."
                }
            }
        }) { Text("Check cloud connection") }
        if (health.isNotEmpty()) Text(health)
        val edge = projectEdge
        if (edge == null) {
            Text("Project edge unavailable. Configure roadEdgeUrl and rebuild.")
        } else {
            Text("Project edge · ${edge.BASE}")
            var status by remember { mutableStateOf("") }
            OutlinedButton(enabled = status != "Connecting…", onClick = {
                status = "Connecting…"
                scope.launch {
                    status = try {
                        val info = edge.probe()
                        "Edge online · queue ${info.queued}/${info.capacity}"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        "Could not verify the edge detector."
                    }
                }
            }) { Text("Check edge connection") }
            if (status.isNotEmpty()) Text(status)
        }
    }
}
