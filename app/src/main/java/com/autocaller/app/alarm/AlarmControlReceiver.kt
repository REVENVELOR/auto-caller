package com.autocaller.app.alarm

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationManagerCompat
import com.autocaller.app.AlarmConstants
import com.autocaller.app.AlarmRingingActivity

class AlarmControlReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getStringExtra(AlarmConstants.EXTRA_ALARM_ID) ?: return
        val sessionId = intent.getStringExtra(AlarmRetryScheduler.EXTRA_SESSION_ID) ?: return
        when (intent.action) {
            ACTION_SNOOZE, AlarmRetryScheduler.ACTION_TIMEOUT -> {
                val result = AlarmRetryScheduler.snooze(context, alarmId, sessionId)
                if (!result.handled) return
                stopRinging(context, alarmId)
                if (!result.retryScheduled) removeOneTimeAlarmIfRequested(context, alarmId)
                UpcomingAlarmNotification.update(context)
                closeRingingActivity(context, sessionId)
            }
            ACTION_STOP -> {
                if (!AlarmRetryScheduler.stop(context, alarmId, sessionId)) return
                stopRinging(context, alarmId)
                removeOneTimeAlarmIfRequested(context, alarmId)
                UpcomingAlarmNotification.update(context)
                closeRingingActivity(context, sessionId)
            }
        }
    }

    private fun stopRinging(context: Context, alarmId: String) {
        context.stopService(Intent(context, AlarmSoundService::class.java))
        NotificationManagerCompat.from(context).cancel(alarmId.hashCode())
    }

    private fun removeOneTimeAlarmIfRequested(context: Context, alarmId: String) {
        val store = AlarmStore(context)
        val alarm = store.load().firstOrNull { it.id == alarmId } ?: return
        if (alarm.repeatDays.isEmpty() && alarm.deleteAfterRuns) {
            store.save(store.load().filterNot { it.id == alarmId })
        }
    }

    private fun closeRingingActivity(context: Context, sessionId: String) {
        context.sendBroadcast(
            Intent(AlarmRingingActivity.ACTION_CLOSE)
                .setPackage(context.packageName)
                .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
        )
    }

    companion object {
        const val ACTION_SNOOZE = "com.autocaller.app.action.SNOOZE_ALARM"
        const val ACTION_STOP = "com.autocaller.app.action.STOP_ALARM"

        fun send(context: Context, action: String, alarmId: String, sessionId: String) {
            context.sendBroadcast(
                Intent(context, AlarmControlReceiver::class.java)
                    .setAction(action)
                    .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarmId)
                    .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
            )
        }

        fun cancelAlarm(context: Context, alarmId: String) {
            AlarmRetryScheduler.cancelForAlarm(context, alarmId)
            context.stopService(Intent(context, AlarmSoundService::class.java))
            NotificationManagerCompat.from(context).cancel(alarmId.hashCode())
        }

        fun pendingIntent(
            context: Context,
            action: String,
            alarmId: String,
            sessionId: String
        ): PendingIntent {
            val intent = Intent(context, AlarmControlReceiver::class.java)
                .setAction(action)
                .setData(Uri.parse("autocaller://control/$action/$alarmId/$sessionId"))
                .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarmId)
                .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
            return PendingIntent.getBroadcast(
                context,
                (alarmId + sessionId + action).hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
