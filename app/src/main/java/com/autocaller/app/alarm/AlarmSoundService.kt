package com.autocaller.app.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.autocaller.app.AlarmConstants
import com.autocaller.app.AlarmRingingActivity
import com.autocaller.app.R
import java.io.IOException

class AlarmSoundService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var alarmId = ""
    private var sessionId = ""
    private var retryCount = 0

    private val stopAfterTimeout = Runnable {
        if (alarmId.isNotBlank() && sessionId.isNotBlank()) {
            AlarmControlReceiver.send(this, AlarmRetryScheduler.ACTION_TIMEOUT, alarmId, sessionId)
        }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        alarmId = intent?.getStringExtra(AlarmConstants.EXTRA_ALARM_ID).orEmpty()
        sessionId = intent?.getStringExtra(AlarmRetryScheduler.EXTRA_SESSION_ID).orEmpty()
        retryCount = intent?.getIntExtra(AlarmRetryScheduler.EXTRA_RETRY_COUNT, 0) ?: 0
        val label = intent?.getStringExtra(EXTRA_LABEL).orEmpty().ifBlank { "Scheduled call" }
        val soundUri = intent?.getStringExtra(EXTRA_SOUND_URI)
            ?.let(Uri::parse)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)

        val notification = buildNotification(label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        stopPlayback()
        startPlayback(soundUri)
        handler.removeCallbacks(stopAfterTimeout)
        handler.postDelayed(stopAfterTimeout, MAX_PLAYBACK_MILLIS)
        return START_NOT_STICKY
    }

    private fun startPlayback(uri: Uri) {
        startAudio(uri, allowDefaultFallback = true)
        vibrator = getSystemService(Vibrator::class.java)
        val pattern = longArrayOf(0, 700, 400)
        if (vibrator?.hasVibrator() == true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(pattern, 0)
            }
        }
    }

    private fun startAudio(uri: Uri, allowDefaultFallback: Boolean) {
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            )
            player.isLooping = true
            player.setOnPreparedListener { prepared ->
                if (mediaPlayer === prepared) prepared.start()
            }
            player.setOnErrorListener { failed, what, extra ->
                Log.e(TAG, "Alarm audio playback failed ($what/$extra)")
                if (mediaPlayer === failed) {
                    mediaPlayer = null
                    failed.release()
                    defaultAlarmUri(uri, allowDefaultFallback)?.let {
                        startAudio(it, allowDefaultFallback = false)
                    }
                }
                true
            }
            player.setDataSource(this, uri)
            player.prepareAsync()
        } catch (e: IOException) {
            handleAudioSetupFailure(player, uri, allowDefaultFallback, e)
        } catch (e: IllegalArgumentException) {
            handleAudioSetupFailure(player, uri, allowDefaultFallback, e)
        } catch (e: IllegalStateException) {
            handleAudioSetupFailure(player, uri, allowDefaultFallback, e)
        } catch (e: SecurityException) {
            handleAudioSetupFailure(player, uri, allowDefaultFallback, e)
        }
    }

    private fun handleAudioSetupFailure(
        player: MediaPlayer,
        uri: Uri,
        allowDefaultFallback: Boolean,
        error: Exception
    ) {
        Log.e(TAG, "Unable to play the selected alarm sound", error)
        if (mediaPlayer === player) mediaPlayer = null
        player.release()
        defaultAlarmUri(uri, allowDefaultFallback)?.let {
            startAudio(it, allowDefaultFallback = false)
        }
    }

    private fun defaultAlarmUri(current: Uri, allowed: Boolean): Uri? {
        if (!allowed) return null
        return RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?.takeIf { it != current }
    }

    private fun stopPlayback() {
        handler.removeCallbacks(stopAfterTimeout)
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
    }

    private fun buildNotification(label: String): Notification {
        val snoozeIntent = AlarmControlReceiver.pendingIntent(
            this,
            AlarmControlReceiver.ACTION_SNOOZE,
            alarmId,
            sessionId
        )
        val stopIntent = AlarmControlReceiver.pendingIntent(
            this,
            AlarmControlReceiver.ACTION_STOP,
            alarmId,
            sessionId
        )
        val ringingIntent = Intent(this, AlarmRingingActivity::class.java)
            .setData(Uri.parse("autocaller://ring/$alarmId"))
            .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarmId)
            .putExtra(AlarmRingingActivity.EXTRA_LABEL, label)
            .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
            .putExtra(AlarmRetryScheduler.EXTRA_RETRY_COUNT, retryCount)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        val ringingPendingIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            val options = ActivityOptions.makeBasic().apply {
                pendingIntentCreatorBackgroundActivityStartMode =
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            PendingIntent.getActivity(
                this,
                alarmId.hashCode(),
                ringingIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                options.toBundle()
            )
        } else {
            PendingIntent.getActivity(
                this,
                alarmId.hashCode(),
                ringingIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, AlarmConstants.SOUND_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_auto_caller)
            .setContentTitle("Alarm ringing")
            .setContentText(label)
            .setContentIntent(ringingPendingIntent)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                NotificationCompat.Action.Builder(null, "Snooze (2m)", snoozeIntent).build()
            )
            .addAction(
                NotificationCompat.Action.Builder(null, "Stop alarm", stopIntent).build()
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                AlarmConstants.SOUND_CHANNEL_ID,
                "Ringing call alarms",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing notification while a scheduled alarm is ringing"
                setSound(null, null)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopPlayback()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val ACTION_START = "com.autocaller.app.action.START_ALARM_SOUND"
        private const val EXTRA_SOUND_URI = "extra_sound_uri"
        private const val EXTRA_LABEL = "extra_alarm_label"
        private const val NOTIFICATION_ID = 8042
        private const val MAX_PLAYBACK_MILLIS = 60_000L
        private const val TAG = "AutoCallerSound"

        fun start(context: Context, alarm: CallAlarm, sessionId: String, retryCount: Int) {
            val intent = Intent(context, AlarmSoundService::class.java)
                .setAction(ACTION_START)
                .putExtra(AlarmConstants.EXTRA_ALARM_ID, alarm.id)
                .putExtra(AlarmRetryScheduler.EXTRA_SESSION_ID, sessionId)
                .putExtra(AlarmRetryScheduler.EXTRA_RETRY_COUNT, retryCount)
                .putExtra(EXTRA_LABEL, alarm.displayLabel)
                .putExtra(EXTRA_SOUND_URI, alarm.ringtoneUri)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
