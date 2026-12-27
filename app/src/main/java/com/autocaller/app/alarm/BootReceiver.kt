package com.autocaller.app.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scheduler = AlarmScheduler(context)
        AlarmStore(context).load().filter { it.enabled }.forEach { scheduler.schedule(it) }
        UpcomingAlarmNotification.update(context)
    }
}
