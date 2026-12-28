package com.timecue.tv.usage

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.timecue.tv.schedule.ScheduleSyncWorker

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        ScheduleSyncWorker.ensurePeriodic(context)
        ScheduleSyncWorker.enqueueOnce(context, onlyIfDue = true)
    }
}
