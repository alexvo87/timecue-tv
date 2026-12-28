package com.timecue.tv.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Button
import android.widget.LinearLayout
import com.timecue.tv.R

data class AppEntry(val pkg: String, val label: String)

object InstalledApps {
    val SUGGESTED = setOf("com.google.android.youtube.tv", "com.netflix.ninja")

    fun launchable(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val categories = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
        return categories
            .flatMap { pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .map { it.activityInfo.packageName }
            .distinct()
            .filter { it != context.packageName }
            .map { AppEntry(it, label(context, it)) }
            .sortedBy { it.label.lowercase() }
    }

    fun label(context: Context, pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        pkg
    }
}

fun buildAppChecklist(
    container: LinearLayout,
    selected: Set<String>,
    onChanged: (Set<String>) -> Unit,
) {
    val context = container.context
    val chosen = selected.toMutableSet()
    val installed = InstalledApps.launchable(context)
    val missing = (selected - installed.map { it.pkg }.toSet()).map { AppEntry(it, context.getString(R.string.apps_missing, it)) }
    container.removeAllViews()
    if (installed.isEmpty() && missing.isEmpty()) {
        container.addSpaced(styledText(context, context.getString(R.string.apps_none_found)))
        return
    }
    for (app in installed + missing) {
        fun caption() = context.getString(
            if (app.pkg in chosen) R.string.app_checked else R.string.app_unchecked,
            app.label,
        )
        val toggle = tvButton(context, caption()) { button: Button ->
            if (!chosen.add(app.pkg)) chosen.remove(app.pkg)
            button.text = caption()
            onChanged(chosen.toSet())
        }
        toggle.textAlignment = android.view.View.TEXT_ALIGNMENT_VIEW_START
        container.addSpaced(toggle, gapDp = 8)
    }
}
