package com.credguard.app.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.credguard.app.MainActivity
import com.credguard.app.R

object NotificationHelper {
    const val ACTION_ALERT = "com.credguard.app.ACTION_ALERT"
    const val CHANNEL_CRITICAL = "credguard_critical"
    const val CHANNEL_INFO = "credguard_info"
    const val RESULT_NOTIFICATIONS_DISABLED = 2
    private const val COLOR_CRITICAL = 0xFFBA1A1A.toInt()
    private const val COLOR_INFO = 0xFF00506E.toInt()

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val critical = NotificationChannel(
            CHANNEL_CRITICAL,
            "高危安全告警",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "提权跳变、内核模块加载、SELinux 降级、kTLS 及系统文件篡改告警"
            enableVibration(true)
        }
        val info = NotificationChannel(
            CHANNEL_INFO,
            "常规监控事件",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "低等级系统调用与常规监控事件通知"
        }
        nm.createNotificationChannel(critical)
        nm.createNotificationChannel(info)
    }

    fun hasPostNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        return nm.areNotificationsEnabled()
    }

    fun canPostNotifications(context: Context, channelId: String = CHANNEL_CRITICAL): Boolean {
        if (!hasPostNotificationPermission(context)) return false
        ensureChannels(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val channel = nm.getNotificationChannel(channelId) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun cleanNotificationTitle(raw: String): String = raw
        .removePrefix("CredGuard 高危告警: ")
        .removePrefix("CredGuard 事件: ")
        .removePrefix("CredGuard: ")
        .trim()
        .ifEmpty { "安全事件" }

    fun postAlert(
        context: Context,
        event: String,
        severity: String,
        tag: String,
        title: String,
        body: String,
        tsMs: Long,
    ): Boolean {
        val isCritical = severity == "critical"
        val channelId = if (isCritical) CHANNEL_CRITICAL else CHANNEL_INFO
        if (!canPostNotifications(context, channelId)) {
            return false
        }

        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, "logs")
            putExtra(MainActivity.EXTRA_ALERT_EVENT, event)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            tag.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cleanedTitle = cleanNotificationTitle(title)
        val notif = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(cleanedTitle)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setColor(if (isCritical) COLOR_CRITICAL else COLOR_INFO)
            .setWhen(if (tsMs > 0L) tsMs else System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setCategory(if (isCritical) Notification.CATEGORY_ALARM else Notification.CATEGORY_STATUS)
            .setContentIntent(pendingIntent)
            .build()

        val notifId = if (tag == "credguard_test") {
            2020
        } else {
            (tag.hashCode() and 0x7FFF_FFFF).coerceAtLeast(3000)
        }
        nm.notify(tag, notifId, notif)
        return true
    }
}
