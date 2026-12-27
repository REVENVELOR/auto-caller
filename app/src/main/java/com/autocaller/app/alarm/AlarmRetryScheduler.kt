package com.autocaller.app.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import com.autocaller.app.AlarmConstants
import com.autocaller.app.AlarmRingingActivity
import com.autocaller.app.MainActivity
import java.util.UUID

data class RingSession(val id: String, val retryCount: Int)
data class RetryResult(val handled: Boolean, val retryScheduled: Boolean)

object AlarmRetryScheduler {
    const val ACTION_RETRY = "com.autocaller.app.action.RETRY_ALARM"
    const val ACTION_TIMEOUT = "com.autocaller.app.action.ALARM_TIMEOUT"
    const val EXTRA_RETRY_COUNT = "extra_retry_count"
    const val EXTRA_IS_RETRY = "extra_is_retry"
    const val EXTRA_SESSION_ID = "extra_ring_session_id"

    private const val PREFS = "auto_caller_retries"
    private const val RETRY_DELAY_MILLIS = 2 * 60 * 1000L
    private const val RESPONSE_TIMEOUT_MILLIS = 60 * 1000L
    const val MAX_RETRIES = 3
    private const val TAG = "AutoCallerRetry"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun sessionKey(id: String) = "active_session_$id"
    private fun retryKey(id: String) = "retry_count_$id"

    fun beginAttempt(
        context: Context,
        alarmId: String,
        isRetry: Boolean,
        requestedRetryCount: Int
    ): RingSession {
        cancelRetryAlarm(context, alarmId)
        val preferences = prefs(context)
        preferences.getString(sessionKey(alarmId), null)?.let {
            cancelTimeout(context, alarmId, it)
        }
        val count = if (isRetry) {
            maxOf(requestedRetryCount, preferences.getInt(retryKey(alarmId), requestedRetryCount))
        } else {
            preferences.edit().remove(retryKey(alarmId)).commit()
            0
        }
        val session = UUID.randomUUID().toString()
        preferences.edit()
            .putString(sessionKey(alarmId), session)
            .putInt(retryKey(alarmId), count)
            .commit()
        scheduleTimeout(context, alarmId, session, count)
        return RingSession(session, count)
    }

    fun isSessionActive(context: Context, alarmId: String, sessionId: String): Boolean =
        prefs(context).getString(sessionKey(alarmId), null) == sessionId

    fun snooze(context: Context, alarmId: String, sessionId: String): RetryResult {
        val retryCount = finishSession(context, alarmId, sessionId)
            ?: return RetryResult(handled = false, retryScheduled = false)
        if (retryCount >= MAX_RETRIES) {
            prefs(context).edit().remove(retryKey(alarmId)).commit()
            return RetryResult(handled = true, retryScheduled = false)
        }

        val nextCount = retryCount + 1
        prefs(context).edit().putInt(retryKey(alarmId), nextCount).commit()
        val scheduled = scheduleRetry(context, alarmId, nextCount)
        if (!scheduled) {
            prefs(context).edit().remove(retryKey(alarmId)).commit()
        }
        return RetryResult(handled = true, retryScheduled = scheduled)
    }

    fun stop(context: Context, alarmId: String, sessionId: String): Boolean {
        if (finishSession(context, alarmId, sessionId) == null) return false
        cancelRetryAlarm(context, alarmId)
        prefs(context).edit().remove(retryKey(alarmId)).commit()
        return true
    }

    fun cancelForAlarm(context: Context, alarmId: String) {
        val activeSession = prefs(context).getString(sessionKey(alarmId), null)
        if (activeSession != null) cancelTimeout(context, alarmId, activeSession)
        cancelRetryAlarm(context, alarmId)
        prefs(context).edit()
            .remove(sessionKey(alarmId))
            .remove(retryKey(alarmId))
            .commit()
        if (activeSession != null) {
            context.sendBroadcast(
                Intent(AlarmRingingActivity.ACTION_CLOSE)
                    .setPackage(context.packageName)
                    .putExtra(EXTRA_SESSION_ID, activeSession)
            )
        }
    }

    private fun finishSession(context: Context, alarmId: String, sessionId: String): Int? {
        val preferences = prefs(context)
        if (preferences.getString(sessionKey(alarmId), null) != sessionId) return null
        val count = preferences.getInt(retryKey(alarmId), 0)
        preferences.edit().remove(sessionKey(alarmId)).commit()
        cancelTimeout(context, alarmId, sessionId)
        return count
    }

    private fun scheduleTimeout(
        context: Context,
        alarmId: String,
        sessionId: String,
        retryCount: Int
    ) {
        val manager = context.getSystemService(AlarmManager::class.java)
        val pendingIntent = timeoutPendingIntent(context, alarmId, sessionId, retryCount)
        val triggerAt = System.currentTimeMillis() + RESPONSE_TIMEOUT_MILLIS
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                manager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "Exact response timeout was denied; using an inexact alarm", e)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            } else {
                manager.set(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
            }
        }
    }

    private fun cancelTimeout(context: Context, alarmId: String, sessionId: String) {
        val pendingIntent = timeoutPendingIntent(context, alarmId, sessionId, 0)
        context.getSystemService(AlarmManager::class.java).cancel(pendingIntent)
        pendingIntent.cancel()
    }

    private fun timeoutPendingIntent(
        context: Context,
        alarmId: String,
        sessionId: String,
        retryCount: Int
    ): PendingIntent {
        val intent = Intent(context, AlarmControlReceiver::class.java)
            .setAction(ACTION_TIMEOUT)
            .setData(Uri.parse("autocaller://timeout/$alarmId/$sessionId"))
            .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
            .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_RETRY_COUNT, retryCount)
        return PendingIntent.getBroadcast(
            context,
            sessionId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun scheduleRetry(context: Context, alarmId: String, retryCount: Int): Boolean {
        val manager = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !manager.canScheduleExactAlarms()) {
            Log.w(TAG, "Retry for $alarmId was not scheduled: exact-alarm access is disabled")
            return false
        }

        val alarm = AlarmStore(context).load().firstOrNull { it.id == alarmId } ?: return false
        val intent = Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_RETRY)
            .setData(Uri.parse("autocaller://retry/$alarmId"))
            .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarmId)
            .putExtra(EXTRA_IS_RETRY, true)
            .putExtra(EXTRA_RETRY_COUNT, retryCount)
        val retryIntent = PendingIntent.getBroadcast(
            context,
            alarmId.hashCode() xor 0x41A7,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showIntent = PendingIntent.getActivity(
            context,
            alarmId.hashCode() xor 0x14A7,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + RETRY_DELAY_MILLIS
        return try {
            manager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), retryIntent)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "Could not schedule exact retry for ${alarm.contactName}", e)
            false
        }
    }

    private fun cancelRetryAlarm(context: Context, alarmId: String) {
        val intent = Intent(context, AlarmReceiver::class.java)
            .setAction(ACTION_RETRY)
            .setData(Uri.parse("autocaller://retry/$alarmId"))
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            alarmId.hashCode() xor 0x41A7,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        context.getSystemService(AlarmManager::class.java).cancel(pendingIntent)
        pendingIntent.cancel()
    }
}
