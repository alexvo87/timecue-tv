package com.timecue.tv.ui

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StyleRes
import com.timecue.tv.R

fun progressPermille(used: Long, limit: Long): Int =
    if (limit <= 0) 1000 else (used * 1000 / limit).coerceIn(0, 1000).toInt()

fun tvButton(context: Context, text: CharSequence, onClick: (Button) -> Unit): Button =
    Button(context, null, 0, R.style.TvButton).apply {
        this.text = text
        setOnClickListener { onClick(this) }
    }

fun styledText(context: Context, text: CharSequence, @StyleRes style: Int = R.style.Text): TextView =
    TextView(context, null, 0, style).apply { this.text = text }

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun LinearLayout.addSpaced(view: View, gapDp: Int = 16, weight: Float = 0f): View {
    val horizontal = orientation == LinearLayout.HORIZONTAL
    val params = LinearLayout.LayoutParams(
        if (weight > 0 && horizontal) 0 else if (horizontal) ViewGroup.LayoutParams.WRAP_CONTENT
        else ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        weight,
    )
    if (childCount > 0) {
        val gap = context.dp(gapDp)
        if (horizontal) params.marginStart = gap else params.topMargin = gap
    }
    addView(view, params)
    return view
}
