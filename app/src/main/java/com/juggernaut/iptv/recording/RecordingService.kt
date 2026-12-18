package com.juggernaut.iptv.recording

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("RECORDING_ID") ?: return
        val rec = RecordingManager.loadAll(context).firstOrNull { it.id == id } ?: return
        RecordingManager.startRecordingNow(context, rec)
    }
}

class RecordingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var recordJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra("RECORDING_ID") ?: ("rec_" + System.currentTimeMillis())
        val title = intent?.getStringExtra("TITLE") ?: "Recording"
        val url = intent?.getStringExtra("STREAM_URL").orEmpty()
        val endTimeMs = intent?.getLongExtra("END_TIME_MS", System.currentTimeMillis() + 3600_000L)
            ?: (System.currentTimeMillis() + 3600_000L)

        startForegroundNotification("Recording: $title")

        if (url.isBlank()) {
            RecordingManager.updateStatus(this, id, "FAILED")
            stopSelf()
            return START_NOT_STICKY
        }

        acquireWakeLock()

        recordJob = scope.launch {
            val safeTitle = RecordingManager.sanitizeName(title)
            val fileName = "${safeTitle}_${System.currentTimeMillis()}.ts"
            val outFile = File(RecordingManager.getRecordingsDir(this@RecordingService), fileName)

            RecordingManager.updateStatus(this@RecordingService, id, "RECORDING", outFile.absolutePath)

            try {
                recordStream(url, outFile, endTimeMs)
                if (outFile.exists() && outFile.length() > 0) {
                    RecordingManager.updateStatus(this@RecordingService, id, "COMPLETED", outFile.absolutePath)
                } else {
                    RecordingManager.updateStatus(this@RecordingService, id, "FAILED")
                }
            } catch (_: Throwable) {
                if (outFile.exists() && outFile.length() > 0) {
                    RecordingManager.updateStatus(this@RecordingService, id, "COMPLETED", outFile.absolutePath)
                } else {
                    RecordingManager.updateStatus(this@RecordingService, id, "FAILED")
                }
            } finally {
                releaseWakeLock()
                stopForeground(true)
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun recordStream(url: String, outFile: File, endTimeMs: Long) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "JuggernautIPTV/1.0")
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val input = resp.body?.byteStream() ?: return

            FileOutputStream(outFile).use { output ->
                val buffer = ByteArray(32 * 1024)
                while (scope.isActive && System.currentTimeMillis() < endTimeMs) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    output.write(buffer, 0, read)
                    output.flush()
                }
            }
        }
    }

    private fun startForegroundNotification(text: String) {
        val channelId = "juggernaut_recording"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                channelId,
                "IPTV Recording",
                NotificationManager.IMPORTANCE_LOW
            )
            nm?.createNotificationChannel(channel)
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notif = builder
            .setContentTitle("Juggernaut Recording")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .build()

        startForeground(9001, notif)
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Juggernaut:Recording")
            wakeLock?.acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        recordJob?.cancel()
        releaseWakeLock()
        scope.cancel()
        super.onDestroy()
    }
}
