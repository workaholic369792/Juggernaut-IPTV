package com.juggernaut.iptv.recording

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ScheduledRecording(
    val id: String,
    val title: String,
    val streamUrl: String,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val status: String = "SCHEDULED", // SCHEDULED, RECORDING, COMPLETED, FAILED
    val filePath: String = ""
)

object RecordingManager {
    private const val PREFS = "juggernaut_recordings"
    private const val KEY_LIST = "scheduled_list"

    fun getRecordingsDir(context: Context): File {
        val dir = File(context.filesDir, "recordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun loadAll(context: Context): MutableList<ScheduledRecording> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LIST, "[]") ?: "[]"
        val list = mutableListOf<ScheduledRecording>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    ScheduledRecording(
                        id = o.optString("id"),
                        title = o.optString("title"),
                        streamUrl = o.optString("streamUrl"),
                        startTimeMs = o.optLong("startTimeMs"),
                        endTimeMs = o.optLong("endTimeMs"),
                        status = o.optString("status", "SCHEDULED"),
                        filePath = o.optString("filePath", "")
                    )
                )
            }
        }
        return list
    }

    fun saveAll(context: Context, list: List<ScheduledRecording>) {
        val arr = JSONArray()
        list.forEach { rec ->
            arr.put(JSONObject().apply {
                put("id", rec.id)
                put("title", rec.title)
                put("streamUrl", rec.streamUrl)
                put("startTimeMs", rec.startTimeMs)
                put("endTimeMs", rec.endTimeMs)
                put("status", rec.status)
                put("filePath", rec.filePath)
            })
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LIST, arr.toString())
            .apply()
    }

    fun upsert(context: Context, recording: ScheduledRecording) {
        val list = loadAll(context)
        val idx = list.indexOfFirst { it.id == recording.id }
        if (idx >= 0) list[idx] = recording else list.add(recording)
        saveAll(context, list)
    }

    fun remove(context: Context, id: String) {
        val list = loadAll(context)
        list.removeAll { it.id == id }
        saveAll(context, list)
    }

    fun updateStatus(context: Context, id: String, status: String, filePath: String? = null) {
        val list = loadAll(context)
        val idx = list.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val updated = list[idx].copy(
                status = status,
                filePath = filePath ?: list[idx].filePath
            )
            list[idx] = updated
            saveAll(context, list)
        }
    }

    fun scheduleRecording(context: Context, recording: ScheduledRecording) {
        upsert(context, recording)
        val delay = recording.startTimeMs - System.currentTimeMillis()
        if (delay <= 3000L) {
            // Start immediately
            startRecordingNow(context, recording)
        } else {
            scheduleAlarm(context, recording)
        }
    }

    fun scheduleAlarm(context: Context, recording: ScheduledRecording) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, RecordingAlarmReceiver::class.java).apply {
            putExtra("RECORDING_ID", recording.id)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pending = PendingIntent.getBroadcast(
            context,
            recording.id.hashCode(),
            intent,
            flags
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recording.startTimeMs, pending)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recording.startTimeMs, pending)
            }
        }.onFailure {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, recording.startTimeMs, pending)
        }
    }

    fun cancelAlarm(context: Context, recordingId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, RecordingAlarmReceiver::class.java).apply {
            putExtra("RECORDING_ID", recordingId)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pending = PendingIntent.getBroadcast(context, recordingId.hashCode(), intent, flags)
        alarmManager.cancel(pending)
    }

    fun startRecordingNow(context: Context, recording: ScheduledRecording) {
        val intent = Intent(context, RecordingService::class.java).apply {
            putExtra("RECORDING_ID", recording.id)
            putExtra("TITLE", recording.title)
            putExtra("STREAM_URL", recording.streamUrl)
            putExtra("END_TIME_MS", recording.endTimeMs)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    fun listSavedFiles(context: Context): List<File> {
        val dir = getRecordingsDir(context)
        return dir.listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun sanitizeName(raw: String): String {
        return raw.replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(50).ifBlank { "record" }
    }
}
