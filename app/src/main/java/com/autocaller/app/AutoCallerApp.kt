package com.autocaller.app

import android.app.Application
import android.app.NotificationChannel
import android.app.Notification
import android.app.NotificationManager
import android.os.Build

class AutoCallerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AlarmConstants.CHANNEL_ID,
                "Auto-call alarms",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent fallback alerts when a scheduled call cannot start automatically"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
            val upcomingChannel = NotificationChannel(
                AlarmConstants.UPCOMING_CHANNEL_ID,
                "Upcoming call alarms",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Silent reminder for the next enabled call alarm"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(upcomingChannel)
        }
    }
}
