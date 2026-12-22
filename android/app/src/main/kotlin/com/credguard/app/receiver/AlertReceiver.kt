package com.credguard.app.receiver

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.credguard.app.notify.NotificationHelper

class AlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != NotificationHelper.ACTION_ALERT) return

        val event = intent.getStringExtra("event").orEmpty().ifBlank { "alert" }
        val severity = intent.getStringExtra("severity").orEmpty().ifBlank { "critical" }
        val tag = intent.getStringExtra("tag").orEmpty().ifBlank { "credguard_$event" }
        val title = intent.getStringExtra("title").orEmpty().ifBlank { "CredGuard Alert" }
        val body = intent.getStringExtra("body").orEmpty()
        val tsMs = intent.getLongExtra("ts", System.currentTimeMillis())

        val reason = intent.getStringExtra("reason")?.takeIf { it.isNotBlank() }
        val pid = intent.getStringExtra("pid")?.toIntOrNull()
        val oldUid = intent.getStringExtra("old_uid")?.toIntOrNull()
        val newUid = intent.getStringExtra("new_uid")?.toIntOrNull()
        val comm = intent.getStringExtra("comm")?.takeIf { it.isNotBlank() }
        val exe = intent.getStringExtra("exe")?.takeIf { it.isNotBlank() }
        val extraPath = intent.getStringExtra("extra_path")?.takeIf { it.isNotBlank() }
        val eventId = intent.getStringExtra("event_id")?.takeIf { it.isNotBlank() }

        val channelId = if (severity == "critical") {
            NotificationHelper.CHANNEL_CRITICAL
        } else {
            NotificationHelper.CHANNEL_INFO
        }

        if (!NotificationHelper.canPostNotifications(context, channelId)) {
            resultCode = NotificationHelper.RESULT_NOTIFICATIONS_DISABLED
            return
        }

        val posted = NotificationHelper.postAlert(
            context = context,
            event = event,
            severity = severity,
            tag = tag,
            title = title,
            body = body,
            tsMs = tsMs,
            reason = reason,
            pid = pid,
            oldUid = oldUid,
            newUid = newUid,
            comm = comm,
            exe = exe,
            extraPath = extraPath,
            eventId = eventId,
        )
        resultCode = if (posted) {
            Activity.RESULT_OK
        } else {
            NotificationHelper.RESULT_NOTIFICATIONS_DISABLED
        }
    }
}
