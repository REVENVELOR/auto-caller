package com.autocaller.app.alarm

import android.Manifest
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.autocaller.app.AlarmConstants
import com.autocaller.app.AlarmRingingActivity
import com.autocaller.app.MainActivity
import com.autocaller.app.R
import com.autocaller.app.alarm.displayLabel

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(AlarmConstants.EXTRA_ALARM_ID) ?: return
        val store = AlarmStore(context)
        val alarm = store.load().firstOrNull { it.id == id } ?: return
        val scheduler = AlarmScheduler(context)
        val isRetry = intent.action == AlarmRetryScheduler.ACTION_RETRY
        val retryCount = intent.getIntExtra(AlarmRetryScheduler.EXTRA_RETRY_COUNT, 0)
        val session = AlarmRetryScheduler.beginAttempt(context, id, isRetry, retryCount)

        if (alarm.repeatDays.isEmpty() && !isRetry) {
            val remaining = store.load().map {
                if (it.id == id) it.copy(enabled = false) else it
            }
            store.save(remaining)
        } else if (alarm.repeatDays.isNotEmpty() && !isRetry) {
            scheduler.schedule(alarm)
        }
        val uri = Uri.parse("tel:${alarm.phoneNumber}")
        val callPermissionGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
                PackageManager.PERMISSION_GRANTED
        val backgroundLaunchAllowed = MainActivity.isVisible ||
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            Settings.canDrawOverlays(context)

        val ringIntent = Intent(context, AlarmRingingActivity::class.java)
            .setData(Uri.parse("autocaller://ring/$id"))
            .putExtra(AlarmConstants.EXTRA_ALARM_ID, id)
            .putExtra(AlarmRingingActivity.EXTRA_LABEL, alarm.displayLabel)
            .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, session.id)
            .putExtra(AlarmRetryScheduler.EXTRA_RETRY_COUNT, session.retryCount)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        val contentIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val options = ActivityOptions.makeBasic().apply {
                pendingIntentCreatorBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            PendingIntent.getActivity(
                context,
                id.hashCode(),
                ringIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                options.toBundle()
            )
        } else {
            PendingIntent.getActivity(
                context,
                id.hashCode(),
                ringIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        val callActionIntent = Intent(
            if (callPermissionGranted) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            uri
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val callIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val options = ActivityOptions.makeBasic().apply {
                pendingIntentCreatorBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            PendingIntent.getActivity(
                context,
                id.hashCode() + 1,
                callActionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                options.toBundle()
            )
        } else {
            PendingIntent.getActivity(
                context,
                id.hashCode() + 1,
                callActionIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = NotificationCompat.Builder(context, AlarmConstants.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_auto_caller)
            .setContentTitle(alarm.displayLabel)
            .setContentText(alarm.phoneNumber)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .addAction(
                NotificationCompat.Action.Builder(
                    null,
                    "Snooze (2m)",
                    AlarmControlReceiver.pendingIntent(
                        context,
                        AlarmControlReceiver.ACTION_SNOOZE,
                        id,
                        session.id
                    )
                )
                    .build()
            )
            .addAction(
                NotificationCompat.Action.Builder(
                    null,
                    if (callPermissionGranted) "Call Now" else "Open dialer",
                    callIntent
                )
                    .build()
            )
            .addAction(
                NotificationCompat.Action.Builder(
                    null,
                    "Stop",
                    AlarmControlReceiver.pendingIntent(
                        context,
                        AlarmControlReceiver.ACTION_STOP,
                        id,
                        session.id
                    )
                )
                    .build()
            )

        if (
            Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
        ) {
            builder.setFullScreenIntent(contentIntent, true)
        }
        val notification = builder.build()

        if (callPermissionGranted && backgroundLaunchAllowed) {
            try {
                context.startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: SecurityException) {
                Log.w(TAG, "CALL_PHONE was revoked before the scheduled call could start")
            } catch (_: ActivityNotFoundException) {
                Log.w(TAG, "No activity can handle a scheduled phone call")
            }
        }

        if (alarm.ringtoneEnabled) {
            try {
                AlarmSoundService.start(context, alarm, session.id, session.retryCount)
            } catch (e: IllegalStateException) {
                Log.e(TAG, "Could not start the alarm sound foreground service", e)
            } catch (e: SecurityException) {
                Log.e(TAG, "Alarm sound foreground service permission was denied", e)
            }
        }
        UpcomingAlarmNotification.update(context)

        val pendingResult = goAsync()
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                if (!AlarmRetryScheduler.isSessionActive(context, id, session.id)) return@postDelayed
                if (backgroundLaunchAllowed) {
                    try {
                        context.startActivity(ringIntent)
                    } catch (_: SecurityException) {
                        Log.w(TAG, "Background launch of the ringing screen was denied")
                    } catch (_: ActivityNotFoundException) {
                        Log.w(TAG, "No activity can display the scheduled alarm")
                    }
                }
                if (
                    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    NotificationManagerCompat.from(context).notify(id.hashCode(), notification)
                }
            } finally {
                pendingResult.finish()
            }
        }, RINGING_ACTIVITY_DELAY_MILLIS)
    }

    private companion object {
        const val TAG = "AutoCallerAlarm"
        const val RINGING_ACTIVITY_DELAY_MILLIS = 1_500L
    }
}
