package com.panandafog.karting

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock

// Renew only while the background tracking loop is actually ticking. Each individual
// acquisition still expires if the loop stalls or exits without detaching the service.
internal class RaceCpuLease {
    val duration = 10 * 60_000L
    private var renewAt = 0L

    fun shouldAcquire(held: Boolean, now: Long): Boolean {
        if (held && now < renewAt) return false
        renewAt = now + duration - 2 * 60_000L
        return true
    }
}

class RaceService : Service() {
    companion object {
        const val RUN = "race.run"
        const val OPEN = "race.open"
        private const val ID = 5001

        fun canNotify(context: Context) = RaceNotifications.enabled(context)
    }

    private val manager by lazy { getSystemService(NotificationManager::class.java) }
    private var run: RaceAssistant.RaceRun? = null
    private var previous: RaceNotice? = null
    private val lease = RaceCpuLease()
    private val cpu by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Karting:PersonalRace")
            .apply { setReferenceCounted(false) }
    }

    internal fun keepAwake(background: Boolean) {
        if (background != cpu.isHeld) engineerEvent { "Service CPU lock requested=$background" }
        if (background && lease.shouldAcquire(cpu.isHeld, SystemClock.elapsedRealtime())) {
            cpu.acquire(lease.duration)
            engineerEvent { "Service CPU lock acquired" }
        }
        if (!background && cpu.isHeld) cpu.release()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val active = RaceAssistant.active
        val id = intent?.getLongExtra(RUN, -1)
        if (intent?.action == RaceNotifications.STOP) {
            if (active != null && id == active.id) {
                engineerEvent { "Service stop from notification" }
                RaceAssistant.stopForHeat()
            }
            if (run == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (active == null || active.id != id || !active.attach(this)) {
            if (run == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        run = active
        try {
            RaceNotifications.ensureChannel(this)
            val notice = RaceNotifications.snapshot(this, active)
            startForeground(ID, notice.ongoing(this, active.id))
            previous = notice
            engineerEvent { "Service running" }
            active.updatePower()
        } catch (e: RuntimeException) {
            engineerEvent { "Service foreground failure=${e.javaClass.simpleName}" }
            active.detached(this)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    internal fun refresh(current: RaceAssistant.RaceRun) {
        if (current !== run) return
        val notice = RaceNotifications.snapshot(this, current)
        if (notice == previous) return
        try {
            manager.notify(ID, notice.ongoing(this, current.id))
            previous = notice
        } catch (_: SecurityException) {
            engineerEvent { "Service notification denied" }
            current.detached(this)
            stopSelf()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        engineerEvent { "Service timeout type=$fgsType" }
        run?.detached(this)
        stopSelf()
    }

    override fun onDestroy() {
        engineerEvent { "Service destroyed" }
        keepAwake(false)
        run?.detached(this)
        run = null
        super.onDestroy()
    }
}
