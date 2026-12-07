package com.trixride

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

object Notifications {
    const val CHANNEL_REC = "recording"
    const val CHANNEL_ALERT = "alerts"
    const val CHANNEL_MEDALS = "medals"

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_REC, "Ride recording", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERT, "Ride alerts", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_MEDALS, "Medals", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun notifId(rideId: String) = 1000 + (rideId.hashCode() and 0xFFFF)

    /** "Didn't look like a ride" prompt with Keep and Discard buttons. */
    fun askKeepOrDiscard(ctx: Context, rideId: String, startMs: Long) {
        createChannels(ctx)
        val id = notifId(rideId)
        fun action(act: String, req: Int) = PendingIntent.getBroadcast(
            ctx, req,
            Intent(ctx, RideDecisionReceiver::class.java).setAction(act)
                .putExtra(RideDecisionReceiver.EXTRA_ID, rideId).putExtra(RideDecisionReceiver.EXTRA_NOTIF, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val open = PendingIntent.getActivity(ctx, id, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Short recording at ${RideRecordingService.timeLabel(startMs)}")
            .setContentText("It didn't look like a ride. Keep it?")
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Keep", action(RideDecisionReceiver.ACTION_KEEP, id * 2)).build())
            .addAction(Notification.Action.Builder(null, "Discard", action(RideDecisionReceiver.ACTION_DISCARD, id * 2 + 1)).build())
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id, n)
    }

    fun cancelFor(ctx: Context, rideId: String) {
        ctx.getSystemService(NotificationManager::class.java).cancel(notifId(rideId))
    }

    fun tapToStart(ctx: Context) {
        createChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 2,
            Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_START_RIDE),
            PendingIntent.FLAG_IMMUTABLE
        )
        ctx.getSystemService(NotificationManager::class.java).notify(
            2, Notification.Builder(ctx, CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Cardo connected")
                .setContentText("Couldn't auto-start. Tap to start recording, and check Settings.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }

    fun medalsUnlocked(ctx: Context, names: List<String>) {
        if (names.isEmpty()) return
        createChannels(ctx)
        val pi = PendingIntent.getActivity(
            ctx, 3, Intent(ctx, LifetimeActivity::class.java).putExtra(LifetimeActivity.EXTRA_MEDALS, true),
            PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (names.size == 1) "Medal unlocked: ${names[0]}" else "${names.size} medals unlocked"
        ctx.getSystemService(NotificationManager::class.java).notify(
            3, Notification.Builder(ctx, CHANNEL_MEDALS)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle(title)
                .setContentText(names.joinToString(", "))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
        )
    }
}

/** Handles Keep / Discard from the notification. */
class RideDecisionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        when (intent.action) {
            ACTION_KEEP -> keep(context, id)
            ACTION_DISCARD -> discard(context, id)
        }
    }

    companion object {
        const val ACTION_KEEP = "com.trixride.KEEP"
        const val ACTION_DISCARD = "com.trixride.DISCARD"
        const val EXTRA_ID = "id"
        const val EXTRA_NOTIF = "notif"

        fun keep(ctx: Context, id: String) {
            RideStore.update(ctx, id) { it.copy(pending = false) }
            Notifications.cancelFor(ctx, id)
            AutoStartLog.add(ctx, "Short recording kept")
            Thread { Medals.checkAndNotify(ctx.applicationContext) }.start()
        }

        fun discard(ctx: Context, id: String) {
            RideStore.delete(ctx, id)
            Notifications.cancelFor(ctx, id)
            AutoStartLog.add(ctx, "Short recording discarded")
        }
    }
}
