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
import com.credguard.app.util.LocaleHelper

object NotificationHelper {
    const val ACTION_ALERT = "com.credguard.app.ACTION_ALERT"
    const val CHANNEL_CRITICAL = "credguard_critical"
    const val CHANNEL_INFO = "credguard_info"
    const val RESULT_NOTIFICATIONS_DISABLED = 2
    private const val COLOR_CRITICAL = 0xFFBA1A1A.toInt()
    private const val COLOR_INFO = 0xFF00506E.toInt()

    fun ensureChannels(context: Context) {
        val ctx = LocaleHelper.wrapContext(context)
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val critical = NotificationChannel(
            CHANNEL_CRITICAL,
            ctx.getString(R.string.notif_channel_critical_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = ctx.getString(R.string.notif_channel_critical_desc)
            enableVibration(true)
        }
        val info = NotificationChannel(
            CHANNEL_INFO,
            ctx.getString(R.string.notif_channel_info_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = ctx.getString(R.string.notif_channel_info_desc)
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

    internal fun cleanNotificationTitle(raw: String, fallback: String = "Security Event"): String = raw
        .removePrefix("CredGuard 高危告警: ")
        .removePrefix("CredGuard 事件: ")
        .removePrefix("CredGuard Critical: ")
        .removePrefix("CredGuard Event: ")
        .removePrefix("CredGuard: ")
        .trim()
        .ifEmpty { fallback }

    fun localizeTitle(
        context: Context,
        event: String,
        rawTitle: String,
        reason: String?,
        oldUid: Int?,
        newUid: Int?,
        extraPath: String?,
    ): String {
        val ctx = LocaleHelper.wrapContext(context)
        return when (event) {
            "test" -> ctx.getString(R.string.notif_title_test)
            "uid_escalation", "commit_creds_escalation" -> if (oldUid != null && newUid != null) {
                ctx.getString(R.string.notif_title_escalation, oldUid, newUid)
            } else {
                cleanNotificationTitle(rawTitle, ctx.getString(R.string.notif_fallback_title))
            }
            "module_load" -> ctx.getString(R.string.notif_title_module_load)
            "selinux_write_enforce" -> ctx.getString(R.string.notif_title_selinux_write)
            "selinux_permissive", "selinux_permissive_initial" -> ctx.getString(R.string.notif_title_selinux_permissive)
            "privileged_exec" -> ctx.getString(R.string.notif_title_priv_exec, reason ?: "suspicious")
            "ktls_attach" -> ctx.getString(R.string.notif_title_ktls)
            "file_integrity_mismatch" -> ctx.getString(R.string.notif_title_integrity, extraPath ?: "system")
            "cap_escalation" -> ctx.getString(R.string.notif_title_cap_escalation)
            "seccomp_bypass" -> ctx.getString(R.string.notif_title_seccomp_bypass)
            "root_persistence_tamper" -> ctx.getString(R.string.notif_title_root_persistence)
            "root_grant_changed" -> ctx.getString(R.string.notif_title_root_grant_changed)
            "usermodehelper_tamper" -> ctx.getString(R.string.notif_title_umh_tamper)
            else -> cleanNotificationTitle(rawTitle, ctx.getString(R.string.notif_fallback_title))
        }
    }

    fun localizeBody(
        context: Context,
        event: String,
        rawBody: String,
        pid: Int?,
        oldUid: Int?,
        newUid: Int?,
        comm: String?,
        exe: String?,
        extraPath: String?,
    ): String {
        val ctx = LocaleHelper.wrapContext(context)
        if (event == "test") {
            return ctx.getString(R.string.notif_body_test)
        }
        if (pid != null && oldUid != null && newUid != null) {
            val appName = resolveShortAppName(ctx, oldUid)
            val actor = buildString {
                if (!appName.isNullOrBlank()) append("$appName · ")
                append("PID $pid (${comm ?: "?"}) UID $oldUid→$newUid")
            }
            val detail = buildString {
                append(actor)
                if (!exe.isNullOrBlank()) append(" | exe=$exe")
                if (!extraPath.isNullOrBlank()) append(" | fd=$extraPath")
            }
            return detail
        }
        return rawBody
    }

    private fun resolveShortAppName(context: Context, uid: Int): String? {
        if (uid < 10_000) return null
        return runCatching {
            val pm = context.packageManager
            val pkg = pm.getPackagesForUid(uid)?.firstOrNull() ?: return null
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(info).toString().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun postAlert(
        context: Context,
        event: String,
        severity: String,
        tag: String,
        title: String,
        body: String,
        tsMs: Long,
        reason: String? = null,
        pid: Int? = null,
        oldUid: Int? = null,
        newUid: Int? = null,
        comm: String? = null,
        exe: String? = null,
        extraPath: String? = null,
        eventId: String? = null,
    ): Boolean {
        val ctx = LocaleHelper.wrapContext(context)
        val isCritical = severity == "critical"
        val channelId = if (isCritical) CHANNEL_CRITICAL else CHANNEL_INFO
        if (!canPostNotifications(ctx, channelId)) {
            return false
        }

        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        val launchIntent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, "logs")
            putExtra(MainActivity.EXTRA_ALERT_EVENT, event)
            // Lets the app scroll to and expand the exact JSONL record (redesign daemon only).
            if (!eventId.isNullOrBlank()) putExtra(MainActivity.EXTRA_EVENT_ID, eventId)
        }
        val pendingIntent = PendingIntent.getActivity(
            ctx,
            tag.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val localizedTitle = localizeTitle(ctx, event, title, reason, oldUid, newUid, extraPath)
        val localizedBody = localizeBody(ctx, event, body, pid, oldUid, newUid, comm, exe, extraPath)
        val notif = Notification.Builder(ctx, channelId)
            .setSmallIcon(R.drawable.ic_stat_shield)
            .setContentTitle(localizedTitle)
            .setContentText(localizedBody)
            .setStyle(Notification.BigTextStyle().bigText(localizedBody))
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
