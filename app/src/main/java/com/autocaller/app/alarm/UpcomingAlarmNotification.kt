package com.autocaller.app.alarm

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.autocaller.app.AlarmConstants
import com.autocaller.app.MainActivity
import com.autocaller.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object UpcomingAlarmNotification {
    private const val NOTIFICATION_ID = 8201

    fun update(context: Context) {
        val notifications = NotificationManagerCompat.from(context)
        val scheduler = AlarmScheduler(context)
        val nextAlarm = AlarmStore(context).load()
            .asSequence()
            .filter { it.enabled }
            .map { alarm ->
                alarm to scheduler.nextTriggerMillis(alarm)
            }
            .minByOrNull { it.second }

        if (nextAlarm == null ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED)
        ) {
            notifications.cancel(NOTIFICATION_ID)
            return
        }

        val (alarm, triggerAtMillis) = nextAlarm
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(triggerAtMillis))
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, AlarmConstants.UPCOMING_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_auto_caller)
            .setLargeIcon(launcherIconBitmap(context))
            .setContentTitle("Auto Caller")
            .setContentText("The $time call alarm for ${alarm.displayLabel} is set")
            .setContentIntent(contentIntent)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(true)
            .build()
        notifications.notify(NOTIFICATION_ID, notification)
    }

    private fun launcherIconBitmap(context: Context): Bitmap {
        BitmapFactory.decodeResource(context.resources, R.mipmap.ic_launcher_round)?.let {
            return it
        }

        val drawable = requireNotNull(ContextCompat.getDrawable(context, R.mipmap.ic_launcher_round))
        val fallbackSize = (48 * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: fallbackSize
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: fallbackSize
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bitmap ->
            drawable.setBounds(0, 0, width, height)
            drawable.draw(Canvas(bitmap))
        }
    }
}
