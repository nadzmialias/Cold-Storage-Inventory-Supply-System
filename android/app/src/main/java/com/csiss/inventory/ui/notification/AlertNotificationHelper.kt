package com.csiss.inventory.ui.notification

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
import com.csiss.inventory.MainActivity
import com.csiss.inventory.R
import com.csiss.inventory.data.SystemAlertRow

object AlertNotificationHelper {
    const val EXTRA_OPEN_ROUTE = "csiss_open_route"
    const val ROUTE_ALERTS = "alerts"

    private const val CHANNEL_ID = "csiss_critical_alerts"
    private const val NOTIFICATION_ID = 1001

    private val lock = Any()
    private var lastNotifiedAlertIds: Set<Long> = emptySet()

    fun reset(context: Context? = null) {
        synchronized(lock) {
            lastNotifiedAlertIds = emptySet()
        }
        if (context != null) {
            runCatching {
                NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
            }
        }
    }

    fun showSystemPopupIfNeeded(context: Context, openAlerts: List<SystemAlertRow>) {
        // Only unacknowledged OPEN alerts should trigger or keep a system notification banner.
        val unacknowledged = openAlerts.filter { it.isOpen }
        if (unacknowledged.isEmpty()) {
            reset(context)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "CSISS Critical Storage Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Pop-up alerts for Low Stock, Expiry, and Temperature breaches"
                enableVibration(true)
            }
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        // Check permission BEFORE recording notified IDs so first-launch grant still fires immediately.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
        }

        val currentIds = unacknowledged.map { it.alertId }.toSet()
        val hasNewAlert: Boolean
        synchronized(lock) {
            if (currentIds == lastNotifiedAlertIds) return
            hasNewAlert = (currentIds - lastNotifiedAlertIds).isNotEmpty()
            lastNotifiedAlertIds = currentIds
        }

        val topAlert = unacknowledged.first()
        val summaryText = if (unacknowledged.size == 1) {
            topAlert.message
        } else {
            "${topAlert.title} (+${unacknowledged.size - 1} more open alerts require attention)"
        }

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_ROUTE, ROUTE_ALERTS)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_csiss)
            .setColor(ContextCompat.getColor(context, R.color.csiss_splash_navy))
            .setContentTitle("CSISS Alert (${unacknowledged.size} Open)")
            .setContentText(summaryText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summaryText))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(!hasNewAlert)
            .setAutoCancel(true)

        if (hasNewAlert) {
            builder.setDefaults(NotificationCompat.DEFAULT_ALL)
        } else {
            builder.setSilent(true)
        }

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build())
    }
}
