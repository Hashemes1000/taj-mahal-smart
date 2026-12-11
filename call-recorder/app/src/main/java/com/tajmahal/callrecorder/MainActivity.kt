package com.tajmahal.callrecorder

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var recordings: LinearLayout
    private var player: MediaPlayer? = null
    private var receiverRegistered = false

    private val recordingsChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { refreshRecordings() }
    }

    private val requiredPermissions: Array<String>
        get() {
            val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            return permissions.toTypedArray()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 24)
            setBackgroundColor(0xFFF7F8F7.toInt())
        }
        root.addView(TextView(this).apply {
            text = "Taj Mahal Call Recorder"
            textSize = 23f
            setTextColor(0xFF167C68.toInt())
            gravity = Gravity.CENTER
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "ضبط تماس فقط پس از فعال‌سازی دستی انجام می‌شود. هنگام تماس برای دریافت بهتر صدای طرف مقابل، بلندگوی گوشی را روشن کنید. هنگام فعال بودن برنامه، اعلان دائمی نمایش داده می‌شود."
            textSize = 15f
            setTextColor(0xFF333333.toInt())
            setPadding(0, 22, 0, 18)
        }, matchWidth())
        status = TextView(this).apply {
            text = "وضعیت: غیرفعال"
            textSize = 16f
            setTextColor(0xFF444444.toInt())
            setPadding(0, 10, 0, 16)
        }
        root.addView(status, matchWidth())
        root.addView(Button(this).apply {
            text = "فعال‌سازی تشخیص تماس و ضبط"
            setOnClickListener { requestPermissionsAndStart() }
        }, matchWidth())
        root.addView(Button(this).apply {
            text = "توقف ضبط خودکار"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CallRecordingService::class.java))
                status.text = "وضعیت: متوقف شد"
                Toast.makeText(this@MainActivity, "سرویس متوقف شد", Toast.LENGTH_SHORT).show()
            }
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "مکالمات ذخیره‌شده"
            textSize = 19f
            setTextColor(0xFF167C68.toInt())
            setPadding(0, 24, 0, 6)
        }, matchWidth())
        root.addView(Button(this).apply {
            text = "به‌روزرسانی فهرست فایل‌ها"
            setOnClickListener { refreshRecordings() }
        }, matchWidth())
        val scroll = ScrollView(this)
        recordings = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(recordings)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(TextView(this).apply {
            text = "فایل‌های جدید در حافظه گوشی، پوشه Music/TajMahalCalls ذخیره می‌شوند و از برنامه‌های مدیریت فایل نیز قابل مشاهده‌اند. این نسخه صدای میکروفون را ضبط می‌کند؛ شنیده‌شدن صدای مشتری به بلندگو و محدودیت گوشی بستگی دارد. قوانین و رضایت طرفین را رعایت کنید."
            textSize = 12f
            setTextColor(0xFF666666.toInt())
            setPadding(0, 14, 0, 0)
        }, matchWidth())
        setContentView(root)
        refreshRecordings()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(CallRecordingService.ACTION_RECORDINGS_CHANGED)
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(recordingsChanged, filter, Context.RECEIVER_NOT_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                registerReceiver(recordingsChanged, filter)
            }
            receiverRegistered = true
        } catch (_: Exception) { }
        refreshRecordings()
    }

    override fun onStop() {
        if (receiverRegistered) {
            try { unregisterReceiver(recordingsChanged) } catch (_: Exception) { }
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshRecordings()
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
    )

    private fun requestPermissionsAndStart() {
        val missing = requiredPermissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
        else startRecorderService()
    }

    private fun startRecorderService() {
        try {
            val intent = Intent(this, CallRecordingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            status.text = "وضعیت: فعال؛ منتظر تماس"
            Toast.makeText(this, "تشخیص تماس فعال شد", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            status.text = "خطا در فعال‌سازی: ${error.localizedMessage ?: "نامشخص"}"
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_PERMISSIONS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) startRecorderService()
            else status.text = "برای کارکرد برنامه، مجوزهای لازم باید تأیید شوند."
        }
    }

    private data class Recording(val uri: Uri, val name: String, val date: Long)

    private fun refreshRecordings() {
        if (!::recordings.isInitialized) return
        recordings.removeAllViews()
        val files = mutableListOf<Recording>()
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DISPLAY_NAME, MediaStore.Audio.Media.DATE_MODIFIED, MediaStore.Audio.Media.RELATIVE_PATH)
            try {
                contentResolver.query(
                    collection, projection,
                    "${MediaStore.Audio.Media.RELATIVE_PATH}=?",
                    arrayOf("Music/TajMahalCalls/"),
                    "${MediaStore.Audio.Media.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        files.add(Recording(Uri.withAppendedPath(collection, id.toString()), cursor.getString(nameCol) ?: "ضبط تماس", cursor.getLong(dateCol) * 1000L))
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(this, "خواندن فهرست فایل‌ها ناموفق بود: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        } else {
            val folder = File(getExternalFilesDir(null), "TajMahalCalls")
            folder.listFiles()?.filter { it.isFile && it.extension == "m4a" }?.forEach {
                files.add(Recording(Uri.fromFile(it), it.name, it.lastModified()))
            }
        }

        if (files.isEmpty()) {
            recordings.addView(TextView(this).apply {
                text = "هنوز فایل صوتی ذخیره نشده است."
                textSize = 14f
                setTextColor(0xFF777777.toInt())
                setPadding(4, 10, 4, 10)
            })
            return
        }
        val formatter = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault())
        files.sortedByDescending { it.date }.forEach { file ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 12, 12, 12)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
            item.addView(TextView(this).apply {
                text = formatter.format(Date(file.date)) + " — " + file.name
                textSize = 14f
                setTextColor(0xFF222222.toInt())
            })
            item.addView(Button(this).apply {
                text = "پخش فایل"
                setOnClickListener { playFile(file) }
            })
            item.addView(Button(this).apply {
                text = "اشتراک‌گذاری فایل"
                setOnClickListener {
                    try {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "audio/mp4"
                            putExtra(Intent.EXTRA_STREAM, file.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, "اشتراک‌گذاری فایل ضبط‌شده"))
                    } catch (e: Exception) {
                        Toast.makeText(this@MainActivity, "اشتراک‌گذاری انجام نشد: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                    }
                }
            })
            recordings.addView(item, matchWidth())
        }
    }

    private fun playFile(file: Recording) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(this@MainActivity, file.uri)
                setOnCompletionListener { it.release(); player = null }
                prepare()
                start()
            }
        } catch (e: Exception) {
            player?.release()
            player = null
            Toast.makeText(this, "پخش فایل ممکن نشد: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object { private const val REQUEST_PERMISSIONS = 410 }
}
