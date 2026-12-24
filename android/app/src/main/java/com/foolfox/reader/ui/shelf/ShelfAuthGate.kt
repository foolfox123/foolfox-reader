package com.foolfox.reader.ui.shelf

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.foolfox.reader.ui.reader.ReaderPrefs

private const val MAX_BIOMETRIC_FAILS = 3

/**
 * 加密书架统一验证：生物识别优先，失败 3 次 / 系统锁定 / 不可用时降级数字口令。
 * 「书架标题切换」与「更多→倒计时改密」共用本组件；trigger 每次自增启动一次新验证。
 * 口令从 ReaderPrefs 动态读取（默认 "456"），验证通过后由调用方决定后续动作。
 */
@Composable
fun ShelfAuthGate(
    trigger: Int,
    subtitle: String = "验证以进入加密书架",
    wrongPasswordText: String = "密码错误，请重试",
    onVerified: () -> Unit,
) {
    val context = LocalContext.current
    val currentOnVerified = rememberUpdatedState(onVerified)
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf(false) }
    var failCount by remember { mutableIntStateOf(0) }
    var promptRef by remember { mutableStateOf<BiometricPrompt?>(null) }

    LaunchedEffect(trigger) {
        if (trigger <= 0) return@LaunchedEffect
        failCount = 0
        passwordInput = ""
        passwordError = false
        showPasswordDialog = false
        val activity = context as? FragmentActivity
        val available = try {
            activity != null &&
                BiometricManager.from(context)
                    .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
                BiometricManager.BIOMETRIC_SUCCESS
        } catch (e: Exception) {
            false
        }
        if (!available || activity == null) {
            showPasswordDialog = true
            return@LaunchedEffect
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                currentOnVerified.value()
            }

            override fun onAuthenticationFailed() {
                val n = ++failCount
                if (n >= MAX_BIOMETRIC_FAILS) {
                    promptRef?.cancelAuthentication()
                    showPasswordDialog = true
                }
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (errorCode == BiometricPrompt.ERROR_LOCKOUT ||
                    errorCode == BiometricPrompt.ERROR_LOCKOUT_PERMANENT
                ) {
                    showPasswordDialog = true
                }
                // ERROR_USER_CANCELED / ERROR_CANCELED：用户主动取消，不做任何变更
            }
        }
        val prompt = BiometricPrompt(activity, executor, callback)
        promptRef = prompt
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("书架加密")
            .setSubtitle(subtitle)
            .setNegativeButtonText("取消")
            .build()
        try {
            prompt.authenticate(info)
        } catch (e: Exception) {
            showPasswordDialog = true
        }
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = { showPasswordDialog = false },
            title = { Text("书架加密") },
            text = {
                Column {
                    Text("生物识别失败，请输入数字密码", fontSize = 14.sp, color = Color.Gray)
                    OutlinedTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it; passwordError = false },
                        singleLine = true,
                        label = { Text("密码") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        isError = passwordError,
                    )
                    if (passwordError) {
                        Text(wrongPasswordText, fontSize = 12.sp, color = Color.Red)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (passwordInput == ReaderPrefs.shelfPassword(context)) {
                        showPasswordDialog = false
                        currentOnVerified.value()
                    } else {
                        passwordError = true
                        passwordInput = ""
                    }
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showPasswordDialog = false }) { Text("取消") } },
        )
    }
}
