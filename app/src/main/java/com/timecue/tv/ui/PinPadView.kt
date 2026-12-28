package com.timecue.tv.ui

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.LayoutInflater
import android.widget.Button
import android.widget.LinearLayout
import com.timecue.tv.R
import com.timecue.tv.databinding.ViewPinPadBinding

class PinPadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    private val binding = ViewPinPadBinding.inflate(LayoutInflater.from(context), this)
    private val entered = StringBuilder()
    private var firstKey: Button? = null
    private val keyDelete = context.getString(R.string.pin_key_delete)
    private val keyDone = context.getString(R.string.pin_key_done)

    var onSubmit: ((String) -> Unit)? = null

    var prompt: CharSequence
        get() = binding.pinPrompt.text
        set(value) {
            binding.pinPrompt.text = value
        }

    var message: CharSequence
        get() = binding.pinMessage.text
        set(value) {
            binding.pinMessage.text = value
        }

    init {
        orientation = VERTICAL
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(keyDelete, "0", keyDone))
        for (row in rows) {
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            for (key in row) {
                val button = tvButton(context, key) { press(key) }
                button.minWidth = context.dp(96)
                line.addSpaced(button, gapDp = 8)
                if (firstKey == null) firstKey = button
            }
            binding.pinKeys.addSpaced(line, gapDp = 8)
        }
        render()
    }

    fun clear() {
        entered.setLength(0)
        render()
    }

    fun focusFirstKey() {
        firstKey?.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            val digit = when (event.keyCode) {
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> event.keyCode - KeyEvent.KEYCODE_0
                in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> event.keyCode - KeyEvent.KEYCODE_NUMPAD_0
                else -> -1
            }
            if (digit >= 0) {
                press(digit.toString())
                return true
            }
            if (event.keyCode == KeyEvent.KEYCODE_DEL) {
                press(keyDelete)
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun press(key: String) {
        when (key) {
            keyDelete -> if (entered.isNotEmpty()) entered.setLength(entered.length - 1)
            keyDone -> {
                val pin = entered.toString()
                clear()
                onSubmit?.invoke(pin)
                return
            }
            else -> if (entered.length < MAX_LENGTH) entered.append(key)
        }
        render()
    }

    private fun render() {
        binding.pinDots.text = context.getString(R.string.pin_dot).repeat(entered.length)
    }

    private companion object {
        const val MAX_LENGTH = 8
    }
}
