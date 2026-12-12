package com.faiq.games

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val gold = Color.parseColor("#D4AF37")
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(t: String, on: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setTextColor(Color.parseColor("#1A1405")); textSize = 15f
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(gold) }
        setOnClickListener { on() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }
        col.addView(TextView(this).apply { text = "فائق الألعاب"; textSize = 30f; setTextColor(gold); gravity = Gravity.CENTER })
        status = TextView(this).apply { textSize = 15f; setTextColor(Color.WHITE); setPadding(0, dp(20), 0, dp(20)) }
        col.addView(status)
        val lp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) } }
        col.addView(btn("منح الأذونات") { askPermissions() }, lp())
        col.addView(btn("تشغيل الشريط") { startBar() }, lp())
        col.addView(btn("إيقاف الشريط") { stopService(Intent(this, OverlayService::class.java)) }, lp())
        col.addView(TextView(this).apply {
            text = "\nملاحظات صريحة:\n• أندرويد لا يسمح بمنح إذن \"الظهور فوق التطبيقات\" تلقائياً، اضغط \"السماح\" مرة واحدة.\n" +
                "• عند كل تسجيل يعرض النظام نافذة موافقة، ولا يمكن تجاوزها.\n" +
                "• القيمة المعروضة هي معدل تحديث الشاشة وليست FPS اللعبة، وقراءة المعالج قد تكون غير متاحة.\n" +
                "• أوضاع الأداء لا ترفع سرعة المعالج، فهذا ممنوع على التطبيقات العادية."
            textSize = 13f; setTextColor(Color.parseColor("#B8AE92"))
        })
        setContentView(ScrollView(this).apply { addView(col) })
        askPermissions()
    }

    override fun onResume() { super.onResume(); refresh() }

    private fun refresh() {
        status.text = if (Settings.canDrawOverlays(this)) "إذن الظهور فوق التطبيقات: مفعّل ✓" else "إذن الظهور فوق التطبيقات: غير مفعّل ✗"
    }

    private fun askPermissions() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else ensureOverlay()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        ensureOverlay()
    }

    private fun ensureOverlay() {
        if (!Settings.canDrawOverlays(this))
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
    }

    private fun startBar() {
        if (!Settings.canDrawOverlays(this)) { ensureOverlay(); return }
        startForegroundService(Intent(this, OverlayService::class.java))
    }
}
