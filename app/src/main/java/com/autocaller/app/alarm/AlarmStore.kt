package com.autocaller.app.alarm

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class AlarmStore(context: Context) {
    private val prefs = context.getSharedPreferences("auto_caller_alarms", Context.MODE_PRIVATE)

    fun load(): List<CallAlarm> {
        val json = prefs.getString("alarms_json", "[]") ?: "[]"
        val array = JSONArray(json)
        return buildList {
            for (i in 0 until array.length()) {
                val o = array.getJSONObject(i)
                val repeat = mutableSetOf<Int>()
                val repeatArray = o.optJSONArray("repeatDays")
                if (repeatArray != null) {
                    for (j in 0 until repeatArray.length()) repeat += repeatArray.getInt(j)
                }
                add(
                    CallAlarm(
                        id = o.getString("id"),
                        contactName = o.optString("contactName", "Unknown"),
                        phoneNumber = o.getString("phoneNumber"),
                        hour = o.getInt("hour"),
                        minute = o.getInt("minute"),
                        repeatDays = repeat,
                        enabled = o.optBoolean("enabled", true),
                        label = o.optString("label", ""),
                        ringtoneEnabled = o.optBoolean("ringtoneEnabled", false),
                        ringtoneUri = if (o.isNull("ringtoneUri")) null else o.optString("ringtoneUri"),
                        ringtoneName = o.optString("ringtoneName", "Default alarm"),
                        deleteAfterRuns = o.optBoolean("deleteAfterRuns", false)
                    )
                )
            }
        }.sortedBy { it.hour * 60 + it.minute }
    }

    fun save(alarms: List<CallAlarm>) {
        val array = JSONArray()
        alarms.forEach { alarm ->
            array.put(JSONObject().apply {
                put("id", alarm.id)
                put("contactName", alarm.contactName)
                put("phoneNumber", alarm.phoneNumber)
                put("hour", alarm.hour)
                put("minute", alarm.minute)
                put("repeatDays", JSONArray(alarm.repeatDays.toList()))
                put("enabled", alarm.enabled)
                put("label", alarm.label)
                put("ringtoneEnabled", alarm.ringtoneEnabled)
                put("ringtoneUri", alarm.ringtoneUri ?: JSONObject.NULL)
                put("ringtoneName", alarm.ringtoneName)
                put("deleteAfterRuns", alarm.deleteAfterRuns)
            })
        }
        prefs.edit().putString("alarms_json", array.toString()).apply()
    }
}
