package com.timecue.tv.usage

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.View
import android.view.WindowManager
import com.timecue.tv.R
import com.timecue.tv.ui.ReminderData
import com.timecue.tv.ui.ReminderView
import com.timecue.tv.ui.TimeUpData
import com.timecue.tv.ui.TimeUpHost
import com.timecue.tv.ui.TimeUpView

class OverlayController(service: AccessibilityService) {
    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val themed = ContextThemeWrapper(service, R.style.Theme_TimeCue)
    private var current: View? = null

    val timeUpShowing: Boolean get() = current is TimeUpView

    fun showReminder(data: ReminderData, onClosed: () -> Unit): Boolean {
        val view = ReminderView(themed)
        view.show(data)
        view.onClose = {
            if (current === view) hide()
            onClosed()
        }
        return attach(view)
    }

    fun showTimeUp(data: TimeUpData, host: TimeUpHost): Boolean {
        val view = TimeUpView(themed)
        view.show(data, host)
        return attach(view)
    }

    fun showTimeUpMessage(text: CharSequence) {
        (current as? TimeUpView)?.showMessage(text)
    }

    fun hide() {
        val view = current ?: return
        current = null
        runCatching { windowManager.removeViewImmediate(view) }
    }

    private fun attach(view: View): Boolean {
        hide()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        return try {
            windowManager.addView(view, params)
            current = view
            true
        } catch (e: RuntimeException) {
            runCatching { windowManager.removeViewImmediate(view) }
            false
        }
    }
}
