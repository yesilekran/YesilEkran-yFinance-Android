package com.yesilekran.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.chaquo.python.Python

/**
 * Pil yönetimi: CPU yalnızca kısa alarm kontrol penceresinde uyanık tutulur; aralarda hiçbir şey çalışmaz.
 * AlarmManager belirlenen süre sonunda WakeReceiver'ı tetikler (kalıcı servis ve bildirim yok).
 */
object PowerCtl {
    private const val ACTION_WAKE = "com.yesilekran.app.ALARM_WAKE"
    private var lock: PowerManager.WakeLock? = null

    /** Süreli wake lock (süre dolunca kendiliğinden bırakılır; Python çökse de takılı kalmaz). Tekrar çağrı süreyi yeniler. */
    @JvmStatic
    @Synchronized
    fun hold(ms: Long) {
        val ctx = AppContext.ctx ?: return
        try {
            val l = lock ?: (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YesilEkran:alarm")
                .also { it.setReferenceCounted(false); lock = it }
            l.acquire(ms)
        } catch (_: Exception) {}
    }

    @JvmStatic
    @Synchronized
    fun release() {
        try { lock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
    }

    private fun wakeIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 3, Intent(ctx, WakeReceiver::class.java).setAction(ACTION_WAKE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    /** delayMs sonra cihazı uyandır (Doze'da da çalışır; aynı PendingIntent öncekini değiştirir). */
    @JvmStatic
    fun scheduleWake(delayMs: Long) {
        val ctx = AppContext.ctx ?: return
        try {
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + delayMs, wakeIntent(ctx)
            )
        } catch (_: Exception) {}
    }

    @JvmStatic
    fun cancelWake() {
        val ctx = AppContext.ctx ?: return
        try { (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(wakeIntent(ctx)) } catch (_: Exception) {}
    }

    private fun battery(): Intent? {
        val ctx = AppContext.ctx ?: return null
        return try { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
    }

    /** Pil yüzdesi (0-100); okunamazsa -1. */
    @JvmStatic
    fun batteryLevel(): Int {
        val i = battery() ?: return -1
        val lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return if (lv < 0 || sc <= 0) -1 else lv * 100 / sc
    }

    @JvmStatic
    fun charging(): Boolean {
        val i = battery() ?: return false
        return i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }

    @JvmStatic
    fun powerSave(): Boolean {
        val ctx = AppContext.ctx ?: return false
        return try { (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode } catch (_: Exception) { false }
    }
}

/**
 * AlarmManager uyandırması: kalıcı servis/bildirim olmadan arka plan alarm kontrolü.
 * Her uyanışta tek seferlik kısa bir kontrol penceresi çalıştırır (alarm_watcher.run_once), sonra bir sonrakini planlar.
 */
class WakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        AppContext.ctx = app
        // Uygulama ekrandaysa arayüz alarmları kendisi izler; zinciri koparmadan sonra tekrar bak
        if (MainActivity.visible) { PowerCtl.scheduleWake(60_000L); return }
        PowerCtl.scheduleWake(300_000L)                 // yedek: Python takılsa/süreç öldürülse de zincir kopmasın
        val pr = goAsync()
        PowerCtl.hold(70_000L)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finishOnce() { if (done.compareAndSet(false, true)) { try { pr.finish() } catch (_: Exception) {} } }
        Handler(Looper.getMainLooper()).postDelayed({ finishOnce() }, 50_000L)   // sistem ~60 sn'de ANR sayar
        Thread {
            try {
                val next = Python.getInstance().getModule("alarm_watcher")
                    .callAttr("run_once", app.filesDir.absolutePath, MainActivity.PORT).toLong()
                if (next < 0) {
                    app.getSharedPreferences("yesilekran", Context.MODE_PRIVATE).edit().putInt("alarmCount", 0).apply()
                    PowerCtl.cancelWake()               // aktif alarm kalmadı: zincir biter
                } else {
                    PowerCtl.scheduleWake(next * 1000L)
                }
            } catch (_: Throwable) {
            } finally {
                PowerCtl.release()
                finishOnce()
            }
        }.start()
    }
}

/** Yeniden başlatma / uygulama güncellemesi sonrası AlarmManager planı silinir; kayıtlı alarm varsa zinciri yeniden kurar. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        AppContext.ctx = app
        val n = app.getSharedPreferences("yesilekran", Context.MODE_PRIVATE).getInt("alarmCount", 0)
        if (n > 0) PowerCtl.scheduleWake(60_000L)
    }
}
