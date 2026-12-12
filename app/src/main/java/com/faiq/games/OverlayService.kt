package com.faiq.games

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Floating edge handle + gold Arabic panel. Costs nothing while idle: stats are sampled (1 per second)
 * only while the panel is open, and the service just holds one tiny overlay window.
 */
class OverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private lateinit var am: AudioManager
    private lateinit var stats: Stats
    private var handle: FrameLayout? = null
    private var handleLp: WindowManager.LayoutParams? = null
    private var panel: ScrollView? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var mode = 1
    private val modeBtns = ArrayList<Button>()
    private var micBtn: Button? = null
    private var statsTv: TextView? = null

    private val GOLD = Color.parseColor("#D4AF37")
    private val DARK = Color.parseColor("#F2150F05")
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val tick = object : Runnable { override fun run() { render(); handler.postDelayed(this, 1000) } }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "فعّل إذن \"الظهور فوق التطبيقات\" أولاً", Toast.LENGTH_LONG).show()
            stopSelf(); return START_NOT_STICKY
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("overlay", "شريط فائق الألعاب", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1, Intent(this, OverlayService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "overlay").setSmallIcon(R.drawable.ic_stat).setContentTitle("فائق الألعاب")
            .setContentText("الشريط يعمل").setOngoing(true).addAction(Notification.Action.Builder(null, "إيقاف", stop).build()).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        if (handle == null) setup()
        return START_NOT_STICKY
    }

    private fun setup() {
        wm = getSystemService(WindowManager::class.java)
        am = getSystemService(AudioManager::class.java)
        stats = Stats(this)
        val h = FrameLayout(this)
        val bar = View(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(Color.argb(150, 255, 255, 255)) }
        }
        h.addView(bar, FrameLayout.LayoutParams(dp(5), dp(48), Gravity.END or Gravity.CENTER_VERTICAL))
        var downX = 0f
        var opened = false
        h.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; opened = false; recCmd(RecorderService.ACTION_PAUSE); true }
                MotionEvent.ACTION_MOVE -> { if (!opened && abs(e.rawX - downX) > dp(24)) { opened = true; openPanel() }; true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!opened && e.actionMasked == MotionEvent.ACTION_UP && abs(e.rawX - downX) < dp(10)) { opened = true; openPanel() }
                    if (!opened) recCmd(RecorderService.ACTION_RESUME)
                    true
                }
                else -> false
            }
        }
        val lp = WindowManager.LayoutParams(dp(22), dp(64), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; y = dp(160) }
        handle = h; handleLp = lp
        wm.addView(h, lp)
    }

    private fun recCmd(action: String) {
        if (RecorderService.recording) startService(Intent(this, RecorderService::class.java).setAction(action))
    }

    // ------------------------------------------------------------------ panel
    private fun tv(t: String, size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); setPadding(0, dp(4), 0, dp(4))
    }

    private fun btn(t: String, on: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.parseColor("#1A1405")); textSize = 13f
        background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(GOLD) }
        setOnClickListener { on() }
    }

    private fun lp() = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(6) }

    private fun slider(label: String, stream: Int): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(tv(label, 13f, GOLD))
        box.addView(SeekBar(this).apply {
            max = am.getStreamMaxVolume(stream); progress = am.getStreamVolume(stream)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) {
                    if (user) try { am.setStreamVolume(stream, p, 0) } catch (_: Exception) {}
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        })
        return box
    }

    private fun openPanel() {
        if (panel != null) return
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setPadding(dp(16), dp(12), dp(16), dp(14))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        head.addView(tv("فائق الألعاب", 20f, GOLD), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(tv("✕", 20f, GOLD).apply { setPadding(dp(12), 0, dp(4), 0); setOnClickListener { closePanel() } })
        col.addView(head)
        statsTv = tv("", 14f)
        col.addView(statsTv)

        micBtn = btn("") { toggleMic() }
        col.addView(micBtn, lp())
        col.addView(slider("صوت اللعبة (الوسائط)", AudioManager.STREAM_MUSIC))
        col.addView(slider("صوت الرنين والتنبيهات", AudioManager.STREAM_RING))

        col.addView(tv("وضع الأداء", 13f, GOLD))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeBtns.clear()
        listOf("قوة", "متوازن", "توفير").forEachIndexed { idx, name ->
            val b = btn(name) { applyMode(idx, true) }
            modeBtns.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        }
        col.addView(row)

        col.addView(btn("تنظيف التطبيقات العالقة") { clean() }, lp())
        col.addView(btn("تسجيل الشاشة بعد 3 ثوانٍ") { startRec(3) }, lp())
        col.addView(btn("تسجيل الشاشة فوراً") { startRec(0) }, lp())
        col.addView(btn("إيقاف التسجيل") { recCmd(RecorderService.ACTION_STOP) }, lp())

        val sv = ScrollView(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(DARK); setStroke(dp(2), GOLD) }
            addView(col)
            setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) { closePanel(); true } else false }
        }
        val pp = WindowManager.LayoutParams(dp(300), WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.END; x = dp(10); y = dp(40) }
        panel = sv
        wm.addView(sv, pp)
        refreshMic(); refreshModes()
        stats.start()
        handler.post(tick)
    }

    private fun closePanel() {
        val p = panel ?: return
        handler.removeCallbacks(tick)
        stats.stop()
        try { wm.removeView(p) } catch (_: Exception) {}
        panel = null; statsTv = null; micBtn = null
        recCmd(RecorderService.ACTION_RESUME)
    }

    private fun render() {
        val ct = stats.cpuTemp()
        val bt = stats.batteryTemp()
        statsTv?.text = "تحديث الشاشة: ${stats.fps} إطار/ث (ليس FPS اللعبة)\n" +
            "المعالج: ${stats.cpu()}\n" +
            "حرارة المعالج: ${ct?.let { "%.1f°م".format(it) } ?: "غير متاحة"}\n" +
            "حرارة البطارية: ${bt?.let { "%.1f°م".format(it) } ?: "؟"}\n" +
            "الحالة الحرارية للنظام: ${stats.thermal()}"
    }

    // ------------------------------------------------------------------ actions
    private fun toggleMic() { try { am.isMicrophoneMute = !am.isMicrophoneMute } catch (_: Exception) {}; refreshMic() }
    private fun refreshMic() { micBtn?.text = if (am.isMicrophoneMute) "المايك مكتوم (اضغط للتشغيل)" else "كتم المايك" }

    private fun refreshModes() = modeBtns.forEachIndexed { i, b -> b.alpha = if (i == mode) 1f else 0.45f }

    /** Modes only change what a normal app may change: Wi-Fi low-latency lock and keep-screen-on. They do NOT change CPU/GPU speed. */
    private fun applyMode(m: Int, user: Boolean) {
        mode = m
        wifiLock?.let { if (it.isHeld) it.release() }
        wifiLock = null
        if (m == 0) try {
            wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "faiq").also { it.acquire() }
        } catch (_: Exception) {}
        val lp = handleLp
        if (lp != null) {
            lp.flags = if (m <= 1) lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            else lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
            try { wm.updateViewLayout(handle, lp) } catch (_: Exception) {}
        }
        refreshModes()
        if (user && m == 2) {
            Toast.makeText(this, "فعّل توفير الطاقة من إعدادات النظام", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    /** Android 8+ only lets apps stop cached background processes of other apps; the effect is limited and apps may restart. */
    private fun clean() {
        val a = getSystemService(ActivityManager::class.java)
        var n = 0
        for (ai in packageManager.getInstalledApplications(0)) {
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 || ai.packageName == packageName) continue
            try { a.killBackgroundProcesses(ai.packageName); n++ } catch (_: Exception) {}
        }
        val mi = ActivityManager.MemoryInfo(); a.getMemoryInfo(mi)
        Toast.makeText(this, "طُلب إيقاف $n تطبيق · الرام المتاحة ${mi.availMem / 1048576} ميغابايت (التأثير محدود)", Toast.LENGTH_LONG).show()
    }

    private fun startRec(delay: Int) {
        if (RecorderService.recording) { Toast.makeText(this, "التسجيل يعمل بالفعل", Toast.LENGTH_SHORT).show(); return }
        closePanel()
        startActivity(Intent(this, CaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("delay", delay))
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (panel != null) closePanel()
        handle?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        handle = null
        wifiLock?.let { if (it.isHeld) it.release() }
        if (::stats.isInitialized) stats.stop()
        super.onDestroy()
    }

    override fun onBind(i: Intent?): IBinder? = null
}
