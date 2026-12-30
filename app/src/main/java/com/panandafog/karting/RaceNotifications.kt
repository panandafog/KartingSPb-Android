package com.panandafog.karting

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent

internal object RaceNotifications {
    const val STOP = "race.stop"
    const val CHANNEL = "personal-race"
    // The system removes the foreground ID as the service stops. The result has its own lifetime.
    private const val RESULT_ID = 5002
    private const val RESULT_DURATION = 5 * 60_000L

    fun enabled(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.radio_channel), NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null); setShowBadge(false) })
    }

    fun clearResult(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
    }

    fun publishResult(context: Context, run: RaceAssistant.RaceRun, elapsed: Long) {
        if (!run.finishing || elapsed !in 0L until RESULT_DURATION || !enabled(context)) return
        try {
            // A very short race can finish before onStartCommand has created the channel.
            ensureChannel(context)
            val result = snapshot(context, run).builder(context)
                .setAutoCancel(true).setTimeoutAfter(RESULT_DURATION - elapsed).build()
            context.getSystemService(NotificationManager::class.java).notify(RESULT_ID, result)
        } catch (_: SecurityException) {
            // Permission may have changed while the last announcement was playing.
        }
    }

    fun snapshot(context: Context, run: RaceAssistant.RaceRun, now: Long = System.currentTimeMillis()): RaceNotice {
        val tracker = if (run.waiting) null else run.tracker
        val board = tracker?.board
        val row = tracker?.driver
        val name = run.simulation?.title ?: row?.takeUnless { it.unnamed }?.name?.trim()
        val title = listOfNotNull(row?.kart?.let { context.getString(R.string.kart, it) },
            row?.position?.let { "P$it" }, name ?: context.getString(run.club.title)).joinToString(" · ")
        val status = when {
            run.lost -> R.string.reconnect
            board == null -> R.string.radio_waiting
            board.state == BoxPhase.FINISHED -> R.string.finished
            board.state == BoxPhase.PAUSED -> R.string.paused
            !board.fresh(now) -> R.string.reconnect
            else -> null
        }
        val text = listOfNotNull(status?.let { context.getString(it) },
            row?.takeIf { it.hasLapCount }?.laps?.let { context.getString(R.string.laps, it) },
            row?.last?.let { context.getString(R.string.last_lap) + " " + lapTime(it) },
            row?.best?.let { context.getString(R.string.best) + " " + lapTime(it) },
            board?.takeUnless { it.state == BoxPhase.FINISHED }?.remaining
                ?.let { context.getString(R.string.laps_left) + " " + it }).joinToString(" · ")
        // Feed packets can be more frequent than the one-second clock in RaceRun.
        val progress = if (status == null) row?.lapFraction(now - now % 1000)?.let { (it * 100).toInt() } else null
        return RaceNotice(run.club, title, name?.let { context.getString(run.club.title) }, text, progress)
    }
}

internal data class RaceNotice(val club: Club, val title: String, val subText: String?, val text: String, val progress: Int?) {
    fun builder(context: Context): Notification.Builder {
        val open = PendingIntent.getActivity(context, club.ordinal, Intent(context, MainActivity::class.java)
            .setAction(RaceService.OPEN).putExtra(RaceService.OPEN, club.key)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(context, RaceNotifications.CHANNEL).setSmallIcon(R.drawable.ic_race)
            .setContentTitle(title).setSubText(subText).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .apply { this@RaceNotice.progress?.let { setProgress(100, it, false) } }
    }

    fun ongoing(context: Context, id: Long): Notification {
        val stop = PendingIntent.getService(context, id.toInt(), Intent(context, RaceService::class.java)
            .setAction(RaceNotifications.STOP).putExtra(RaceService.RUN, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return builder(context).setOngoing(true)
            .addAction(Notification.Action.Builder(null, context.getString(R.string.radio_stop), stop).build()).build()
    }
}
