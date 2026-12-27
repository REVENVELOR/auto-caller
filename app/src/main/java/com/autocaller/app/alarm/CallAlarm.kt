package com.autocaller.app.alarm

data class CallAlarm(
    val id: String,
    val contactName: String,
    val phoneNumber: String,
    val hour: Int,
    val minute: Int,
    val repeatDays: Set<Int> = emptySet(),
    val enabled: Boolean = true,
    val label: String = "",
    val ringtoneEnabled: Boolean = false,
    val ringtoneUri: String? = null,
    val ringtoneName: String = "Default alarm",
    val deleteAfterRuns: Boolean = false
)

val CallAlarm.displayLabel: String
    get() = label.trim().ifBlank {
        contactName.takeUnless { it.isBlank() || it.equals("Unknown", ignoreCase = true) } ?: "Alarm"
    }
