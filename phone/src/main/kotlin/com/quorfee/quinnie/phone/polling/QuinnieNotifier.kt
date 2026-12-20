package com.quorfee.quinnie.phone.polling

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
import com.quorfee.quinnie.phone.MainActivity
import com.quorfee.quinnie.phone.R

/**
 * Android notification emitter for newly discovered pending decisions and PR updates (T1.4.1).
 */
class AndroidPollDeltaNotifier(
    context: Context,
) : PollDeltaNotifier {
    private val appContext = context.applicationContext

    override fun notify(projectName: String, delta: PollNotificationDelta) {
        if (delta.isEmpty) return
        if (!canPostNotifications()) return
        ensureChannel()

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val decisionCount = delta.newDecisions.size
        val prCount = delta.newOrUpdatedPrs.size

        val title = when {
            decisionCount > 0 && prCount > 0 ->
                "$projectName: $decisionCount decision(s), $prCount PR update(s)"
            decisionCount == 1 ->
                "$projectName: Decision needed"
            decisionCount > 1 ->
                "$projectName: $decisionCount decisions needed"
            prCount == 1 ->
                "$projectName: PR #${delta.newOrUpdatedPrs.first().pullRequest.number} updated"
            else ->
                "$projectName: $prCount PR updates"
        }

        val body = when {
            decisionCount > 0 -> delta.newDecisions.first().prompt
            prCount > 0 -> delta.newOrUpdatedPrs.first().pullRequest.title
            else -> ""
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_quinnie)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID_SUMMARY, notification)
        }
    }

    private fun canPostNotifications(): Boolean {
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel() {
        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.notification_channel_alerts_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = appContext.getString(R.string.notification_channel_alerts_description)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "quinnie_alerts"
        private const val NOTIFICATION_ID_SUMMARY = 1401
    }
}
