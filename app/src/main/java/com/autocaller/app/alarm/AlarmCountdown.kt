package com.autocaller.app.alarm

object AlarmCountdown {
    private const val MINUTE_MILLIS = 60_000L
    private const val HOUR_MILLIS = 60 * MINUTE_MILLIS
    private const val DAY_MILLIS = 24 * HOUR_MILLIS

    fun textFor(alarm: CallAlarm, scheduler: AlarmScheduler, nowMillis: Long): String {
        val triggerAtMillis = scheduler.nextTriggerMillis(alarm, nowMillis)
        return formatDuration(triggerAtMillis - nowMillis)
    }

    fun formatDuration(durationMillis: Long): String {
        val remaining = durationMillis.coerceAtLeast(0)
        if (remaining < MINUTE_MILLIS) return "Ring in less than a minute"

        val totalMinutes = remaining / MINUTE_MILLIS
        if (remaining < HOUR_MILLIS) {
            return "Ring in ${totalMinutes} ${unit(totalMinutes, "minute")}"
        }

        val totalHours = totalMinutes / 60
        if (remaining < DAY_MILLIS) {
            val hours = totalHours
            val minutes = totalMinutes % 60
            return if (minutes == 0L) {
                "Ring in $hours hr"
            } else {
                "Ring in $hours hr $minutes min"
            }
        }

        val days = totalHours / 24
        val hours = totalHours % 24
        return if (hours == 0L) {
            "Ring in ${days} ${unit(days, "day")}"
        } else {
            "Ring in ${days} ${unit(days, "day")} $hours hr"
        }
    }

    private fun unit(value: Long, singular: String): String =
        if (value == 1L) singular else "${singular}s"
}
