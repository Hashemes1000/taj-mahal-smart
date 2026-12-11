package com.tajmahal.callrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.telephony.TelephonyManager
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallRecordingService : Service() {
    private var recorder: MediaRecorder? = null
    private var receiverRegistered = false
    private var recordingFile: File? = null
    private var pendingRecordingUri: Uri? = null
    private var recordingDescriptor: ParcelFileDescriptor? = null

    private val phoneReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
                TelephonyManager.EXTRA_STATE_OFFHOOK -> startRecording()
                TelephonyManager.EXTRA_STATE_IDLE -> stopRecording()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        registerPhoneReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRecording()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification("فعال؛ منتظر تماس")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
        val telephony = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        if (telephony.callState == TelephonyManager.CALL_STATE_OFFHOOK) startRecording()
        return START_STICKY
    }

    private fun registerPhoneReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(phoneReceiver, filter, Context.RECEIVER_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                registerReceiver(phoneReceiver, filter)
            }
            receiverRegistered = true
        } catch (e: Exception) {
            Log.e(TAG, "Could not register phone state receiver", e)
        }
    }

    private fun startRecording() {
        if (recorder != null) return
        var candidate: MediaRecorder? = null
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val mediaRecorder = createRecorder()
            candidate = mediaRecorder
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, "Call_$stamp.m4a")
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/TajMahalCalls")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("ساخت فایل در پوشه Music ممکن نشد")
                pendingRecordingUri = uri
                recordingDescriptor = contentResolver.openFileDescriptor(uri, "w")
                    ?: throw IllegalStateException("باز کردن فایل ذخیره‌سازی ممکن نشد")
                mediaRecorder.setOutputFile(recordingDescriptor!!.fileDescriptor)
            } else {
                val folder = File(getExternalFilesDir(null), "TajMahalCalls")
                if (!folder.exists() && !folder.mkdirs()) throw IllegalStateException("پوشه ذخیره‌سازی ساخته نشد")
                val output = File(folder, "Call_$stamp.m4a")
                mediaRecorder.setOutputFile(output.absolutePath)
                recordingFile = output
            }
            mediaRecorder.prepare()
            mediaRecorder.start()
            recorder = mediaRecorder
            updateNotification("در حال ضبط؛ برای شنیدن طرف مقابل بلندگو را روشن کنید")
        } catch (e: Exception) {
            Log.e(TAG, "Recording could not start", e)
            try { candidate?.reset() } catch (_: Exception) { }
            try { candidate?.release() } catch (_: Exception) { }
            closeRecordingDescriptor()
            pendingRecordingUri?.let { try { contentResolver.delete(it, null, null) } catch (_: Exception) { } }
            pendingRecordingUri = null
            recordingFile?.delete()
            recordingFile = null
            updateNotification("ضبط شروع نشد؛ محدودیت دستگاه یا مجوز میکروفون")
        }
    }

    private fun createRecorder(): MediaRecorder {
        val mediaRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        // Voice-recognition input is tuned for clear speech and avoids some device-specific mic processing.
        // Android still may silence third-party capture during cellular calls; speakerphone may be required.
        mediaRecorder.setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mediaRecorder.setAudioSamplingRate(44100)
        mediaRecorder.setAudioEncodingBitRate(128000)
        return mediaRecorder
    }

    private fun stopRecording() {
        val active = recorder ?: return
        var finalized = false
        try {
            active.stop()
            finalized = true
        } catch (e: RuntimeException) {
            Log.w(TAG, "Recording was too short to finalize", e)
        } finally {
            try { active.reset() } catch (_: Exception) { }
            try { active.release() } catch (_: Exception) { }
            recorder = null
        }
        closeRecordingDescriptor()
        if (Build.VERSION.SDK_INT >= 29) {
            val uri = pendingRecordingUri
            if (uri != null) {
                try {
                    if (finalized) {
                        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                        val count = contentResolver.update(uri, values, null, null)
                        if (count == 0) throw IllegalStateException("ثبت نهایی فایل در حافظه ناموفق بود")
                    } else contentResolver.delete(uri, null, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Could not finalize saved recording", e)
                    try { contentResolver.delete(uri, null, null) } catch (_: Exception) { }
                }
            }
            pendingRecordingUri = null
        } else if (!finalized) {
            recordingFile?.delete()
        }
        recordingFile = null
        sendBroadcast(Intent(ACTION_RECORDINGS_CHANGED).setPackage(packageName))
        updateNotification(if (finalized) "تماس پایان یافت؛ فایل در Music/TajMahalCalls ذخیره شد" else "ضبط کوتاه بود و فایل ناقص حذف شد")
    }

    private fun closeRecordingDescriptor() {
        try { recordingDescriptor?.close() } catch (_: Exception) { }
        recordingDescriptor = null
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun buildNotification(message: String): Notification {
        val stopIntent = Intent(this, CallRecordingService::class.java).apply { action = ACTION_STOP }
        val stopPending = PendingIntent.getService(this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val openIntent = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Taj Mahal Call Recorder")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "توقف", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "وضعیت ضبط تماس",
                NotificationManager.IMPORTANCE_LOW).apply {
                description = "اعلان دائمی هنگام فعال بودن ضبط تماس"
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        stopRecording()
        closeRecordingDescriptor()
        if (receiverRegistered) {
            try { unregisterReceiver(phoneReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RECORDINGS_CHANGED = "com.tajmahal.callrecorder.RECORDINGS_CHANGED"
        private const val TAG = "TajMahalRecorder"
        private const val CHANNEL_ID = "taj_mahal_call_recording"
        private const val NOTIFICATION_ID = 7301
        private const val ACTION_STOP = "com.tajmahal.callrecorder.STOP"
    }
}
