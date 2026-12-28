package com.timecue.tv.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.timecue.tv.R
import com.timecue.tv.databinding.ActivityPinBinding
import com.timecue.tv.graph
import com.timecue.tv.parent.PinManager
import com.timecue.tv.parent.PinResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PinActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityPinBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.pinScreenTitle.setText(R.string.main_admin)
        val pad = binding.pinScreenPad
        pad.prompt = getString(R.string.pin_prompt_parent)
        pad.focusFirstKey()
        pad.onSubmit = { pin ->
            pad.message = getString(R.string.pin_checking)
            lifecycleScope.launch {
                val result = withContext(Dispatchers.Default) { graph.pinManager.verify(pin) }
                if (result == PinResult.Ok) {
                    graph.adminSession.open()
                    startActivity(Intent(this@PinActivity, AdminActivity::class.java))
                    finish()
                } else {
                    pad.message = Texts.pin(this@PinActivity, result)
                }
            }
        }
    }
}

class ChangePinActivity : SessionActivity() {

    private var oldPin: String? = null
    private var newPin: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityPinBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.pinScreenTitle.setText(R.string.change_pin_title)
        val pad = binding.pinScreenPad
        pad.prompt = getString(R.string.pin_prompt_current)
        pad.focusFirstKey()
        pad.onSubmit = { pin ->
            when {
                oldPin == null -> {
                    pad.message = getString(R.string.pin_checking)
                    lifecycleScope.launch {
                        val result = withContext(Dispatchers.Default) { graph.pinManager.verify(pin) }
                        if (result == PinResult.Ok) {
                            oldPin = pin
                            pad.message = ""
                            pad.prompt = getString(R.string.pin_prompt_new)
                        } else {
                            pad.message = Texts.pin(this@ChangePinActivity, result)
                        }
                    }
                }
                newPin == null ->
                    if (PinManager.isValidFormat(pin)) {
                        newPin = pin
                        pad.message = ""
                        pad.prompt = getString(R.string.pin_prompt_repeat)
                    } else {
                        pad.message = Texts.pin(this, PinResult.InvalidFormat)
                    }
                pin != newPin -> {
                    newPin = null
                    pad.message = getString(R.string.pin_mismatch)
                    pad.prompt = getString(R.string.pin_prompt_new)
                }
                else -> lifecycleScope.launch {
                    val result = withContext(Dispatchers.Default) { graph.pinManager.change(oldPin!!, pin) }
                    if (result == PinResult.Ok) {
                        finish()
                    } else {
                        oldPin = null
                        newPin = null
                        pad.prompt = getString(R.string.pin_prompt_current)
                        pad.message = Texts.pin(this@ChangePinActivity, result)
                    }
                }
            }
        }
    }
}
