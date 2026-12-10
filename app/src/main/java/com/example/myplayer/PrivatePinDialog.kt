package com.example.myplayer

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PinPanel = Color(0xFF151D26)
private val PinAccent = Color(0xFF83DCCB)
private val PinMuted = Color(0xFF9AA8B5)
private val PinRed = Color(0xFFFF8888)

private const val PRIVATE_SPACE_PREFS = "private_space"
private const val PIN_HASH_KEY = "pin_hash"

// PIN 只存 SHA-256，不存明文；4 位数字，防随手翻看，不是加密
fun hashPin(pin: String): String {
    val bytes = java.security.MessageDigest.getInstance("SHA-256").digest(pin.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

fun readPinHash(context: Context): String? =
    context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE).getString(PIN_HASH_KEY, null)

fun writePinHash(context: Context, hash: String?) {
    context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE).edit().apply {
        if (hash == null) remove(PIN_HASH_KEY) else putString(PIN_HASH_KEY, hash)
    }.apply()
}

fun isPinCorrect(context: Context, pin: String): Boolean {
    val saved = readPinHash(context) ?: return false
    return runCatching { hashPin(pin) == saved }.getOrDefault(false)
}

// 私密空间 PIN：mode = "setup"（首次设置，输两遍）/ "verify"（验证，带忘记 PIN）/ "change"（先验旧 PIN，再设新 PIN）
// 成功调 onSuccess；取消调 onDismiss；忘记 PIN 由调用方经 onForgotPin 处理（重置：清 PIN + 全部移出隐藏空间）
@Composable
fun PrivatePinDialog(
    mode: String,
    onSuccess: () -> Unit,
    onDismiss: () -> Unit,
    onForgotPin: (() -> Unit)? = null
) {
    val context = LocalContext.current
    var step by remember(mode) { mutableStateOf(if (mode == "change") "verify_old" else if (mode == "setup") "setup_first" else "verify") }
    var firstPin by remember(mode) { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val title = when (step) {
        "verify_old" -> "输入旧 PIN"
        "setup_first" -> "设置 PIN"
        "setup_second" -> "再次输入 PIN"
        else -> "输入 PIN"
    }
    val err = error
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter { c -> c.isDigit() }.take(4) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("4 位数字 PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                )
                if (err != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(err, color = PinRed, fontSize = 12.sp)
                }
                if (step == "verify" && onForgotPin != null) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onForgotPin, contentPadding = PaddingValues(0.dp)) {
                        Text("忘记 PIN", color = PinMuted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.length == 4,
                onClick = {
                    when (step) {
                        "verify", "verify_old" -> {
                            if (isPinCorrect(context, input)) {
                                if (step == "verify_old") {
                                    step = "setup_first"; input = ""; error = null
                                } else onSuccess()
                            } else {
                                error = if (step == "verify_old") "旧 PIN 不正确" else "PIN 不正确"
                                input = ""
                            }
                        }
                        "setup_first" -> {
                            firstPin = input; input = ""; step = "setup_second"; error = null
                        }
                        "setup_second" -> {
                            if (input == firstPin) {
                                writePinHash(context, hashPin(input))
                                onSuccess()
                            } else {
                                error = "两次输入不一致，请重新输入"
                                input = ""
                                firstPin = ""
                                step = "setup_first"
                            }
                        }
                    }
                }
            ) { Text(if (step == "setup_first") "下一步" else if (step == "setup_second") "完成" else "确认", color = PinAccent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = PinPanel,
        titleContentColor = Color.White,
        textContentColor = PinMuted
    )
}
