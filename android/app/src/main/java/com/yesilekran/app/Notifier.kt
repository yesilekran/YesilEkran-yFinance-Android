package com.yesilekran.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Android bildirimleri: alarm bildirimi (yüksek öncelik, sesli). Sabit/kalıcı bildirim yoktur. */
object Notifier {
    const val CH_ALARM = "alarms"
    const val CH_SERVICE = "service"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH_ALARM) == null) {
            val ch = NotificationChannel(CH_ALARM, "Fiyat alarmları", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Fiyat alarmı tetiklendiğinde bildirim gösterir"
            ch.enableVibration(true)
            nm.createNotificationChannel(ch)
        }
        // Eski sürümlerin sabit "alarm izleme" bildirim kanalı artık kullanılmıyor
        if (nm.getNotificationChannel(CH_SERVICE) != null) nm.deleteNotificationChannel(CH_SERVICE)
    }

    fun openAppIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(ctx, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun hasPermission(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /** Python (alarm_watcher) ve arayüz köprüsü tarafından çağrılır. Aynı anahtar aynı bildirimi günceller (çift bildirim olmaz). */
    @JvmStatic
    fun notifyAlarm(title: String, text: String, key: String) {
        val ctx = AppContext.ctx ?: return
        if (!hasPermission(ctx)) return
        ensureChannels(ctx)
        val n = NotificationCompat.Builder(ctx, CH_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()
        try {
            NotificationManagerCompat.from(ctx).notify(key.hashCode(), n)
        } catch (_: SecurityException) {
        }
    }
}
