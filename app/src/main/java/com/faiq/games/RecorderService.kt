package com.faiq.games

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast

/** Screen recorder (MediaProjection + MediaRecorder, video only, saved to Movies/FaiqGames). */
@Suppress("DEPRECATION")
class RecorderService : Service() {
    companion object {
        const val ACTION_START = "start"; const val ACTION_STOP = "stop"
        const val ACTION_PAUSE = "pause"; const val ACTION_RESUME = "resume"
        @Volatile var recording = false
    }

    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var pfd: ParcelFileDescriptor? = null
    private var uri: Uri? = null
    private var finishing = false
    private var pendingCode = 0
    private var pendingData: Intent? = null

    private fun note(text: String): Notification {
        val stop = PendingIntent.getService(this, 2, Intent(this, RecorderService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "rec").setSmallIcon(R.drawable.ic_stat).setContentTitle("فائق الألعاب")
            .setContentText(text).setOngoing(true).addAction(Notification.Action.Builder(null, "إيقاف", stop).build()).build()
    }

    private fun buzz(ms: Long) {
        try { getSystemService(Vibrator::class.java).vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) } catch (_: Exception) {}
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_START -> {
                if (recording || pendingData != null) return START_NOT_STICKY
                getSystemService(NotificationManager::class.java)
                    .createNotificationChannel(NotificationChannel("rec", "تسجيل الشاشة", NotificationManager.IMPORTANCE_LOW))
                // Must be a foreground service of type mediaProjection BEFORE the projection is created (Android 14).
                startForeground(2, note("جارٍ التحضير…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                pendingCode = i.getIntExtra("code", 0)
                pendingData = i.getParcelableExtra("data")
                countdown(i.getIntExtra("delay", 0))
            }
            ACTION_STOP -> finish(true)
            ACTION_PAUSE -> if (recording) try { recorder?.pause() } catch (_: Exception) {}
            ACTION_RESUME -> if (recording) try { recorder?.resume() } catch (_: Exception) {}
        }
        return START_NOT_STICKY
    }

    private fun countdown(c: Int) {
        if (c <= 0) { begin(); return }
        getSystemService(NotificationManager::class.java).notify(2, note("يبدأ التسجيل بعد $c"))
        buzz(60)
        handler.postDelayed({ countdown(c - 1) }, 1000)
    }

    private fun begin() {
        val data = pendingData ?: run { finish(false); return }
        try {
            val dm = DisplayMetrics()
            getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(dm)
            var w = dm.widthPixels; var h = dm.heightPixels
            val s = 1920f / maxOf(w, h)
            if (s < 1f) { w = (w * s).toInt(); h = (h * s).toInt() }
            w = w and 1.inv(); h = h and 1.inv()

            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "faiq_${System.currentTimeMillis()}.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FaiqGames")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val u = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v) ?: throw IllegalStateException("no uri")
            uri = u
            pfd = contentResolver.openFileDescriptor(u, "w")

            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            r.setVideoSize(w, h)
            r.setVideoFrameRate(60)
            r.setVideoEncodingBitRate((w.toLong() * h * 60 / 10).toInt().coerceIn(8_000_000, 40_000_000))
            r.setOutputFile(pfd!!.fileDescriptor)
            r.prepare()
            recorder = r

            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(pendingCode, data)
            projection = p
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { finish(true) } }, handler)
            display = p.createVirtualDisplay("faiq", w, h, dm.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null)
            r.start()
            recording = true
            pendingData = null
            buzz(250)
            getSystemService(NotificationManager::class.java).notify(2, note("جارٍ التسجيل…"))
        } catch (e: Exception) {
            Toast.makeText(this, "تعذّر بدء التسجيل: ${e.message}", Toast.LENGTH_LONG).show()
            finish(false)
        }
    }

    private fun finish(save: Boolean) {
        if (finishing) return
        finishing = true
        handler.removeCallbacksAndMessages(null)
        var ok = save && recording
        try { recorder?.stop() } catch (_: RuntimeException) { ok = false }
        try { recorder?.release() } catch (_: Exception) {}
        try { display?.release() } catch (_: Exception) {}
        try { projection?.stop() } catch (_: Exception) {}
        try { pfd?.close() } catch (_: Exception) {}
        val u = uri
        if (u != null) {
            if (ok) contentResolver.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
            else try { contentResolver.delete(u, null, null) } catch (_: Exception) {}
        }
        if (ok) Toast.makeText(this, "تم حفظ الفيديو في Movies/FaiqGames", Toast.LENGTH_LONG).show()
        recording = false; recorder = null; display = null; projection = null; pfd = null; uri = null; pendingData = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (!finishing) finish(true); super.onDestroy() }
    override fun onBind(i: Intent?): IBinder? = null
}
