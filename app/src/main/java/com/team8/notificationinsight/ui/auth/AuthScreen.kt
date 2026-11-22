package com.team8.notificationinsight.ui.auth

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.SessionState
import com.team8.notificationinsight.data.auth.MIN_PASSWORD_LENGTH

/** Team authentication form, using the shared theme and callbacks at the composition root. */
@Composable
fun AuthScreen(form: AuthFormState, session: SessionState,
    onEmail: (String) -> Unit, onPassword: (String) -> Unit, onConfirmation: (String) -> Unit,
    onSubmit: () -> Unit, onSwitch: () -> Unit, onRetry: () -> Unit) {
    Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(if (form.mode == AuthMode.SIGN_IN) "로그인" else "회원가입", style = MaterialTheme.typography.headlineSmall)
        when (session) {
            SessionState.Checking, SessionState.SigningOut -> {
                CircularProgressIndicator()
                Text(if (session == SessionState.SigningOut) "수집을 중지하고 로그아웃하는 중입니다." else "로그인 상태를 확인하고 있습니다.")
            }
            is SessionState.Unavailable -> {
                Text(if (session.error.retryable) "로그인 상태를 확인하지 못했습니다. 다시 확인해 주세요."
                    else "현재 로그인을 사용할 수 없습니다. 앱 관리자에게 설정을 확인해 주세요.")
                form.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                OutlinedButton(onClick = onRetry) { Text("다시 확인") }
            }
            SessionState.SignedOut -> {
                val signUp = form.mode == AuthMode.SIGN_UP
                fun errorFor(field: String) = form.fieldError?.takeIf { it.first == field }?.second
                Field("이메일", form.email, onEmail, errorFor("email"), form.submitting, false)
                Field("비밀번호", form.password, onPassword, errorFor("password"), form.submitting, true)
                if (signUp) {
                    Text("비밀번호는 ${MIN_PASSWORD_LENGTH}자 이상 입력해 주세요.", style = MaterialTheme.typography.bodySmall)
                    Field("비밀번호 확인", form.confirmation, onConfirmation, errorFor("confirmation"), form.submitting, true)
                }
                form.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = onSubmit, enabled = !form.submitting, modifier = Modifier.fillMaxWidth()) {
                    Text(if (form.submitting) "처리 중" else if (signUp) "가입하기" else "로그인")
                }
                TextButton(onClick = onSwitch, enabled = !form.submitting) { Text(if (signUp) "이미 계정이 있어요 · 로그인" else "처음이에요 · 회원가입") }
            }
            is SessionState.Active -> Unit // The root renders collection/records for ACTIVE.
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, error: String?, submitting: Boolean, secret: Boolean) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        enabled = !submitting, isError = error != null, supportingText = error?.let { { Text(it) } },
        visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Email, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth())
}
