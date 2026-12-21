package com.example.myplayer

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

private val PinRed = Color(0xFFFF8888)
private const val PRIVATE_SPACE_PREFS = "private_space"
private const val PIN_HASH_KEY = "pin_hash"
private const val PIN_ITERATIONS = 120_000
private const val PIN_KEY_BITS = 256
private const val PIN_SALT_BYTES = 16
private const val PIN_FAILURES_KEY = "pin_failed_attempts"
private const val PIN_LOCKOUT_UNTIL_KEY = "pin_lockout_until"

private fun toHex(bytes: ByteArray): String =
    bytes.joinToString("") { byte -> "%02x".format(java.util.Locale.US, byte.toInt() and 0xff) }

private fun fromHex(value: String): ByteArray? {
    if (value.isEmpty() || value.length % 2 != 0 || !value.all { it in "0123456789abcdefABCDEF" }) return null
    return runCatching { ByteArray(value.length / 2) { index -> value.substring(index * 2, index * 2 + 2).toInt(16).toByte() } }.getOrNull()
}

internal fun legacySha256PinHash(pin: String): String =
    toHex(MessageDigest.getInstance("SHA-256").digest(pin.toByteArray(Charsets.UTF_8)))

private fun derivePinKey(pin: String, salt: ByteArray, iterations: Int, algorithm: String): ByteArray {
    val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, PIN_KEY_BITS)
    return try {
        SecretKeyFactory.getInstance(algorithm).generateSecret(spec).encoded
    } finally {
        spec.clearPassword()
    }
}

// Per-record random salt + PBKDF2. SHA-1 is a provider compatibility fallback
// for older Android releases without PBKDF2-HMAC-SHA256.
fun hashPin(pin: String): String {
    require(pin.length in 4..8 && pin.all { it in '0'..'9' }) { "PIN must contain 4 to 8 ASCII digits" }
    val salt = ByteArray(PIN_SALT_BYTES).also { SecureRandom().nextBytes(it) }
    val (label, algorithm) = try {
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        "pbkdf2_sha256" to "PBKDF2WithHmacSHA256"
    } catch (_: Exception) {
        "pbkdf2_sha1" to "PBKDF2WithHmacSHA1"
    }
    val derived = derivePinKey(pin, salt, PIN_ITERATIONS, algorithm)
    return label + "$" + PIN_ITERATIONS + "$" + toHex(salt) + "$" + toHex(derived)
}

internal fun verifyPinHash(pin: String, encoded: String): Boolean {
    if (pin.isEmpty() || !pin.all { it in '0'..'9' }) return false
    return try {
        // Legacy unsalted SHA-256 values remain readable; a successful login
        // is transparently upgraded to PBKDF2 by isPinCorrect.
        if (encoded.length == 64 && encoded.all { it in "0123456789abcdefABCDEF" }) {
            val expected = fromHex(encoded) ?: return false
            val actual = fromHex(legacySha256PinHash(pin)) ?: return false
            MessageDigest.isEqual(expected, actual)
        } else {
            val parts = encoded.split('$')
            if (parts.size != 4) return false
            val algorithm = when (parts[0]) {
                "pbkdf2_sha256" -> "PBKDF2WithHmacSHA256"
                "pbkdf2_sha1" -> "PBKDF2WithHmacSHA1"
                else -> return false
            }
            val iterations = parts[1].toIntOrNull()?.takeIf { it in 10_000..1_000_000 } ?: return false
            val salt = fromHex(parts[2])?.takeIf { it.size == PIN_SALT_BYTES } ?: return false
            val expected = fromHex(parts[3])?.takeIf { it.size == PIN_KEY_BITS / 8 } ?: return false
            MessageDigest.isEqual(expected, derivePinKey(pin, salt, iterations, algorithm))
        }
    } catch (_: Exception) {
        false
    }
}

fun readPinHash(context: Context): String? =
    context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE).getString(PIN_HASH_KEY, null)

fun writePinHash(context: Context, hash: String?) {
    context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE).edit().apply {
        if (hash == null) remove(PIN_HASH_KEY) else putString(PIN_HASH_KEY, hash)
        remove(PIN_FAILURES_KEY)
        remove(PIN_LOCKOUT_UNTIL_KEY)
    }.apply()
}

fun pinLockoutRemainingMs(context: Context): Long {
    val until = context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE)
        .getLong(PIN_LOCKOUT_UNTIL_KEY, 0L)
    return (until - System.currentTimeMillis()).coerceAtLeast(0L)
}

private fun recordPinFailure(context: Context) {
    val prefs = context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE)
    val failures = prefs.getInt(PIN_FAILURES_KEY, 0) + 1
    val lockoutMs = when {
        failures >= 15 -> 30 * 60_000L
        failures >= 10 -> 5 * 60_000L
        failures >= 5 -> 30_000L
        else -> 0L
    }
    prefs.edit().putInt(PIN_FAILURES_KEY, failures)
        .putLong(PIN_LOCKOUT_UNTIL_KEY, if (lockoutMs > 0L) System.currentTimeMillis() + lockoutMs else 0L)
        .apply()
}

fun isPinCorrect(context: Context, pin: String): Boolean {
    if (pinLockoutRemainingMs(context) > 0L) return false
    val saved = readPinHash(context) ?: return false
    val valid = verifyPinHash(pin, saved)
    if (!valid) {
        recordPinFailure(context)
        return false
    }
    val prefs = context.getSharedPreferences(PRIVATE_SPACE_PREFS, Context.MODE_PRIVATE)
    prefs.edit().remove(PIN_FAILURES_KEY).remove(PIN_LOCKOUT_UNTIL_KEY).apply()
    if (saved.length == 64 && saved.all { it in "0123456789abcdefABCDEF" }) {
        writePinHash(context, hashPin(pin))
    }
    return true
}

// mode: setup（首次设置）/ verify（验证）/ change（先验旧 PIN，再设新 PIN）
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
    var input by remember(mode) { mutableStateOf("") }
    var error by remember(mode) { mutableStateOf<String?>(null) }

    val isSettingNewPin = step == "setup_first" || step == "setup_second"
    val title = when (step) {
        "verify_old" -> stringResource(R.string.player_enter_old_pin)
        "setup_first" -> stringResource(R.string.player_set_new_pin)
        "setup_second" -> stringResource(R.string.player_reenter_new_pin)
        else -> stringResource(R.string.player_enter_pin)
    }
    val label = if (isSettingNewPin) stringResource(R.string.player_pin_6_to_8_digits) else stringResource(R.string.player_pin_4_to_8_digits)
    val err = error
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.filter { c -> c in '0'..'9' }.take(8) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(label) },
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
                        Text(stringResource(R.string.player_forgot_pin), color = Muted, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = input.length >= if (isSettingNewPin) 6 else 4,
                onClick = {
                    when (step) {
                        "verify", "verify_old" -> {
                            if (isPinCorrect(context, input)) {
                                if (step == "verify_old" || input.length < 6) {
                                    step = "setup_first"
                                    firstPin = ""
                                    input = ""
                                    error = if (mode == "verify") context.getString(R.string.player_old_pin_verified) else null
                                } else onSuccess()
                            } else {
                                val remaining = pinLockoutRemainingMs(context)
                                error = if (remaining > 0L) {
                                    context.getString(R.string.player_pin_lockout_wait, (remaining + 999L) / 1000L)
                                } else if (step == "verify_old") context.getString(R.string.player_old_pin_incorrect) else context.getString(R.string.player_pin_incorrect)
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
                                error = context.getString(R.string.player_pin_mismatch)
                                input = ""
                                firstPin = ""
                                step = "setup_first"
                            }
                        }
                    }
                }
            ) { Text(if (step == "setup_first") stringResource(R.string.player_next_step) else if (step == "setup_second") stringResource(R.string.player_done) else stringResource(R.string.player_confirm), color = Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.player_cancel)) } },
        containerColor = Panel,
        titleContentColor = AppTheme.colors.text,
        textContentColor = Muted
    )
}
