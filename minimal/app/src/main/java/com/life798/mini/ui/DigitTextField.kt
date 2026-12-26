package com.life798.mini.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import top.yukonga.miuix.kmp.basic.TextField

/** 编辑时同步保留输入法的选区和组合态，只把变动的数字同步给业务层。 */
@Composable
internal fun DigitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    maxLength: Int,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Number,
    enabled: Boolean = true,
    keyboardOptions: KeyboardOptions? = null,
    keyboardActions: KeyboardActions? = null,
) {
    var editor by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var observedValue by remember { mutableStateOf(value) }
    val pendingInputs = remember { mutableListOf<String>() }
    // 只应用业务层真正变化后的值。输入回调先更新本地编辑态，父级 StateFlow
    // 重组可能稍后到达，重放上一版 value 会把 IME 的光标退回旧位置。
    if (value != observedValue) {
        SideEffect {
            observedValue = value
            val echoedInput = pendingInputs.lastIndexOf(value)
            if (echoedInput >= 0) {
                repeat(echoedInput + 1) { pendingInputs.removeAt(0) }
            } else {
                pendingInputs.clear()
            }
            if (echoedInput < 0 && editor.text != value) {
                editor = TextFieldValue(value, TextRange(value.length))
            }
        }
    }
    TextField(
        value = editor,
        onValueChange = { edit ->
            val digits = edit.text.trim()
            // 整次拒绝超长粘贴，防止截出另一个有效车码。
            if (digits.length <= maxLength && digits.all { it in '0'..'9' }) {
                val changed = digits != editor.text
                editor = if (digits == edit.text) edit else edit.trimToDigits(digits)
                if (changed) {
                    pendingInputs += digits
                    if (pendingInputs.size > 32) pendingInputs.removeAt(0)
                    onValueChange(digits)
                }
            }
        },
        label = label,
        singleLine = true,
        keyboardOptions = keyboardOptions ?: KeyboardOptions(keyboardType = keyboardType),
        keyboardActions = keyboardActions ?: KeyboardActions.Default,
        enabled = enabled,
        modifier = modifier,
    )
}

private fun TextFieldValue.trimToDigits(digits: String): TextFieldValue {
    val start = text.indexOf(digits)
    fun offset(position: Int) = (position - start).coerceIn(0, digits.length)
    return TextFieldValue(digits, TextRange(offset(selection.start), offset(selection.end)))
}
