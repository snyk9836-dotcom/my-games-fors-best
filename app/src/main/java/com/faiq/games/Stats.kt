package com.faiq.games

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.view.Choreographer
import java.io.File

/**
 * Stats that Android lets a normal app read. Nothing here runs unless start() is called (only while the panel is open).
 * - fps: how often THIS overlay is drawn = the screen refresh rate. It is NOT the game's FPS (no public API for that).
 * - cpu(): needs /proc/stat, which Android 8+ blocks for apps; shows "unavailable" when blocked.
 */
class Stats(private val ctx: Context) {
    @Volatile var fps = 0
    private var frames = 0
    private var winStart = 0L
    private var running = false
    private var lastTotal = 0L
    private var lastIdle = 0L

    private val cb = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val now = frameTimeNanos / 1_000_000
            if (winStart == 0L) winStart = now
            frames++
            if (now - winStart >= 1000) { fps = (frames * 1000L / (now - winStart)).toInt(); frames = 0; winStart = now }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start() {
        if (running) return
        running = true; frames = 0; winStart = 0L; lastTotal = 0L
        Choreographer.getInstance().postFrameCallback(cb)
    }

    fun stop() { running = false; Choreographer.getInstance().removeFrameCallback(cb) }

    fun cpu(): String = try {
        val p = File("/proc/stat").bufferedReader().use { it.readLine() }.trim().split(Regex("\\s+")).drop(1).map { it.toLong() }
        val idle = p[3] + p[4]
        val total = p.sum()
        val first = lastTotal == 0L
        val dt = total - lastTotal
        val di = idle - lastIdle
        lastTotal = total; lastIdle = idle
        if (first || dt <= 0) "…" else "${(100 * (dt - di) / dt).toInt()}%"
    } catch (_: Exception) { "غير متاح (أندرويد يمنعه)" }

    /** Best effort: thermal zones are unreadable on most phones; returns null then. */
    fun cpuTemp(): Float? {
        try {
            File("/sys/class/thermal").listFiles()?.filter { it.name.startsWith("thermal_zone") }?.forEach { z ->
                val type = try { File(z, "type").readText().trim().lowercase() } catch (_: Exception) { "" }
                if (type.contains("cpu") || type.contains("soc") || type.contains("tsens")) {
                    val v = try { File(z, "temp").readText().trim().toFloat() } catch (_: Exception) { return@forEach }
                    return if (v > 1000f) v / 1000f else v
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun batteryTemp(): Float? {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return if (t == Int.MIN_VALUE) null else t / 10f
    }

    fun thermal(): String = when (ctx.getSystemService(PowerManager::class.java).currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "طبيعية"
        PowerManager.THERMAL_STATUS_LIGHT -> "خفيفة"
        PowerManager.THERMAL_STATUS_MODERATE -> "متوسطة"
        PowerManager.THERMAL_STATUS_SEVERE -> "عالية"
        else -> "حرجة"
    }
}
