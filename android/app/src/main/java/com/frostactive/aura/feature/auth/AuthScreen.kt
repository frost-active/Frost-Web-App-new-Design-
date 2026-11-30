package com.frostactive.aura.feature.auth

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.frostactive.aura.ui.components.*
import com.frostactive.aura.ui.theme.Frost
import kotlinx.coroutines.launch

@Composable
fun AuthScreen(vm: AuthViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var showPassword by remember { mutableStateOf(false) }

    FrostBackground {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(56.dp))
            Text("FROST", style = MaterialTheme.typography.displaySmall, color = Frost.colors.gold, letterSpacing = 8.sp)
            Text("AURA", style = MaterialTheme.typography.labelMedium, color = Frost.colors.muted, letterSpacing = 10.sp)
            Spacer(Modifier.height(40.dp))

            AnimatedContent(s.mode, label = "title") { mode ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when (mode) { AuthMode.LOGIN -> "Welcome back"; AuthMode.REGISTER -> "Create your account"; AuthMode.RESET -> "Reset password" },
                        style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when (mode) {
                            AuthMode.LOGIN -> "Your habits, beautifully in sync."
                            AuthMode.REGISTER -> "Set up in under a minute."
                            AuthMode.RESET -> "We'll email you a link to choose a new password."
                        },
                        style = MaterialTheme.typography.bodyMedium, color = Frost.colors.muted, textAlign = TextAlign.Center,
                    )
                }
            }
            Spacer(Modifier.height(28.dp))

            GlassCard(Modifier.fillMaxWidth()) {
                if (s.mode == AuthMode.REGISTER) {
                    FrostField(s.name, vm::onName, "Your name", Icons.Filled.Person, imeAction = ImeAction.Next, onNext = { focus.moveFocus(FocusDirection.Down) })
                    Spacer(Modifier.height(12.dp))
                }
                FrostField(s.email, vm::onEmail, "Email", Icons.Filled.Email, keyboardType = KeyboardType.Email,
                    imeAction = if (s.mode == AuthMode.RESET) ImeAction.Done else ImeAction.Next,
                    onNext = { focus.moveFocus(FocusDirection.Down) }, onDone = { vm.submit() })
                if (s.mode != AuthMode.RESET) {
                    Spacer(Modifier.height(12.dp))
                    FrostField(
                        s.password, vm::onPassword, "Password", Icons.Filled.Lock, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
                        visual = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(), onDone = { vm.submit() },
                        trailing = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (showPassword) "Hide password" else "Show password")
                            }
                        },
                    )
                }
                if (s.mode == AuthMode.LOGIN) {
                    TextButton(onClick = { vm.setMode(AuthMode.RESET) }, Modifier.align(Alignment.End)) { Text("Forgot password?") }
                } else Spacer(Modifier.height(8.dp))

                s.error?.let { ErrorBanner(it, Modifier.padding(bottom = 12.dp), onDismiss = vm::dismissError) }
                s.info?.let { InfoBanner(it, Modifier.padding(bottom = 12.dp), icon = Icons.Filled.MarkEmailRead) }

                PrimaryButton(
                    when (s.mode) { AuthMode.LOGIN -> "Sign in"; AuthMode.REGISTER -> "Create account"; AuthMode.RESET -> "Send reset link" },
                    onClick = vm::submit, enabled = s.canSubmit, loading = s.busy, modifier = Modifier.fillMaxWidth(),
                )
                if (s.mode != AuthMode.RESET) {
                    Spacer(Modifier.height(12.dp))
                    SecondaryButton("Continue with Google", onClick = {
                        scope.launch { vm.googleToken(GoogleSignIn.requestIdToken(context)) }
                    }, enabled = !s.busy, icon = Icons.Filled.AccountCircle, modifier = Modifier.fillMaxWidth())
                }
            }
            Spacer(Modifier.height(20.dp))
            TextButton(onClick = { vm.setMode(if (s.mode == AuthMode.REGISTER) AuthMode.LOGIN else AuthMode.REGISTER) }) {
                Text(
                    when (s.mode) { AuthMode.LOGIN -> "New to FROST Aura? Create an account"; else -> "Already have an account? Sign in" },
                    color = Frost.colors.gold,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun FrostField(
    value: String, onChange: (String) -> Unit, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    modifier: Modifier = Modifier, keyboardType: KeyboardType = KeyboardType.Text, imeAction: ImeAction = ImeAction.Next,
    visual: VisualTransformation = VisualTransformation.None, onNext: () -> Unit = {}, onDone: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null, singleLine: Boolean = true, enabled: Boolean = true, supporting: String? = null, isError: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, modifier = modifier.fillMaxWidth(), singleLine = singleLine, enabled = enabled,
        leadingIcon = icon?.let { { Icon(it, null) } }, trailingIcon = trailing, visualTransformation = visual, isError = isError,
        supportingText = supporting?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        keyboardActions = KeyboardActions(onNext = { onNext() }, onDone = { onDone() }),
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary, unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
        ),
    )
}
