package com.panandafog.karting

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager

class RaceService : Service() {
    companion object {
        const val RUN = "race.run"
        const val OPEN = "race.open"
        private const val STOP = "race.stop"
        private const val CHANNEL = "personal-race"
        private const val ID = 5001

        fun canNotify(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private var run: RaceAssistant.RaceRun? = null
    private var previous: String? = null
    private val cpu by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Karting:PersonalRace")
    }

    internal fun keepAwake(background: Boolean) {
        if (background && !cpu.isHeld) cpu.acquire(120 * 60 * 1000L)
        if (!background && cpu.isHeld) cpu.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = RaceAssistant.active
        val id = intent?.getLongExtra(RUN, -1)
        if (intent?.action == STOP) {
            if (active != null && id == active.id) RaceAssistant.stopForHeat()
            if (run == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (active == null || active.id != id || !active.attach(this)) {
            if (run == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        run = active
        try {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.radio_channel),
                NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); setShowBadge(false) })
            startForeground(ID, notification(active))
            active.updatePower()
        } catch (_: RuntimeException) {
            active.detached(this)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    internal fun refresh(current: RaceAssistant.RaceRun) {
        if (current !== run) return
        val old = previous
        val updated = notification(current)
        if (previous != old) manager.notify(ID, updated)
    }

    private fun notification(current: RaceAssistant.RaceRun): Notification {
        val club = current.club
        val board = if (current.waiting) null else current.tracker.board
        val row = if (current.waiting) null else current.tracker.driver
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, club.ordinal, Intent(this, MainActivity::class.java)
            .setAction(OPEN).putExtra(OPEN, club.key)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        val stop = PendingIntent.getService(this, current.id.toInt(), Intent(this, RaceService::class.java)
            .setAction(STOP).putExtra(RUN, current.id), flags)
        val title = listOfNotNull(getString(club.title), row?.kart?.let { getString(R.string.kart, it) },
            row?.position?.let { "P$it" }).joinToString(" · ")
        val status = when {
            current.lost -> getString(R.string.reconnect)
            board == null -> getString(R.string.radio_waiting)
            board.state == BoxPhase.FINISHED -> getString(R.string.finished)
            board.state == BoxPhase.PAUSED -> getString(R.string.paused)
            else -> null
        }
        val text = listOfNotNull(status, row?.takeIf { it.hasLapCount }?.laps?.let { getString(R.string.laps, it) },
            row?.last?.let { getString(R.string.last_lap) + " " + lapTime(it) },
            row?.best?.let { getString(R.string.best) + " " + lapTime(it) },
            board?.remaining?.let { getString(R.string.laps_left) + " " + it }).joinToString(" · ")
        previous = title + text
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_race)
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .addAction(Notification.Action.Builder(null, getString(R.string.radio_stop), stop).build()).build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        run?.detached(this)
        stopSelf()
    }

    override fun onDestroy() {
        keepAwake(false)
        run?.detached(this)
        run = null
        super.onDestroy()
    }
}
