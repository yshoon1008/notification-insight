package com.team8.notificationinsight.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.team8.notificationinsight.core.model.SessionState
import com.team8.notificationinsight.data.auth.MIN_PASSWORD_LENGTH
import com.team8.notificationinsight.ui.settings.SettingsHeader
import com.team8.notificationinsight.ui.theme.AppTheme

/**
 * 로그인·회원가입 화면(SCR-02·03, T-07). 로그인 뒤 수집 준비로 넘어가는 이동은 루트 내비게이션(T-17)이 맡는다.
 * 그 전까지는 로그인된 계정과 로그아웃을 이 화면에 보여 준다.
 */
@Composable
fun AuthScreen(
    form: AuthFormState,
    session: SessionState,
    model: AuthViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = if (form.mode == AuthMode.SIGN_IN) "로그인" else "회원가입"
    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader(title, onBack, sampleNotice = null)
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (session) {
                is SessionState.Active -> SignedIn(session, model::signOut)
                SessionState.Checking, SessionState.SigningOut -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("  로그인 상태를 확인하는 중", color = AppTheme.colors.textSecondary)
                }
                is SessionState.Unavailable -> {
                    Text("로그인을 사용할 수 없어요.", style = MaterialTheme.typography.titleMedium)
                    Text("app 폴더에 google-services.json이 있는지 확인해 주세요. 저장된 기록은 지우지 않아요.",
                        color = AppTheme.colors.textSecondary)
                    OutlinedButton(onClick = { model.retry() }) { Text("다시 확인") }
                }
                SessionState.SignedOut -> Form(form, model)
            }
        }
    }
}

@Composable
private fun SignedIn(session: SessionState.Active, onSignOut: () -> Unit) {
    Text("로그인됨", style = MaterialTheme.typography.titleMedium)
    Text("계정 UID: ${session.context.ownerUid}", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
    Text("수집 준비 화면 연결은 루트 내비게이션 작업(T-17)에서 이어져요.", style = MaterialTheme.typography.bodySmall,
        color = AppTheme.colors.textTertiary)
    OutlinedButton(onClick = onSignOut) { Text("로그아웃") }
}

@Composable
private fun Form(form: AuthFormState, model: AuthViewModel) {
    val signUp = form.mode == AuthMode.SIGN_UP
    fun errorFor(field: String) = form.fieldError?.takeIf { it.first == field }?.second
    Field("이메일", form.email, model::editEmail, errorFor("email"), form.submitting, KeyboardType.Email, secret = false)
    Field("비밀번호", form.password, model::editPassword,
        errorFor("password") ?: if (signUp) "${MIN_PASSWORD_LENGTH}자 이상" else null, form.submitting, KeyboardType.Password, secret = true,
        isError = errorFor("password") != null)
    if (signUp) {
        Field("비밀번호 확인", form.confirmation, model::editConfirmation, errorFor("confirmation"), form.submitting,
            KeyboardType.Password, secret = true)
    }
    if (form.message != null) Text(form.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    Button(onClick = model::submit, enabled = !form.submitting, modifier = Modifier.fillMaxWidth()) {
        Text(if (form.submitting) "처리 중" else if (signUp) "가입하기" else "로그인")
    }
    TextButton(onClick = model::switchMode, enabled = !form.submitting, modifier = Modifier.fillMaxWidth()) {
        Text(if (signUp) "이미 계정이 있어요 · 로그인" else "처음이에요 · 회원가입")
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    supporting: String?,
    submitting: Boolean,
    keyboard: KeyboardType,
    secret: Boolean,
    isError: Boolean = supporting != null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        enabled = !submitting,
        isError = isError,
        supportingText = supporting?.let { { Text(it) } },
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
}
