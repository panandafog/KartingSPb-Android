package com.panandafog.karting

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.core.graphics.scale
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException

internal suspend fun <T> optionalPrimo(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal data class PrimoProfileKey(val linkedID: String?)

/** One instance per signed-in account. Only small thumbnails and recent lookups stay in RAM. */
internal class PrimoDirectory(private val account: PrimoAccount, val owner: String) {
    val bestTimes = Snapshots<Map<String, String>, List<BestPage>>(6, lifetime = 120_000)
    val profilePages = Snapshots<PrimoProfileKey, JSONObject>(12)
    val historyPage = Snapshots<Unit, PrimoHistory>(1)
    val progressSeries = Snapshots<Unit, List<PrimoTrend>>(1, budget = 4000,
        weight = { series -> series.sumOf { it.runs.size } })
    val portraits = Snapshots<String, Bitmap>(8, lifetime = 180_000, budget = 4 * 1024 * 1024,
        weight = { it.allocationByteCount })
    private val photos = Recent<Bitmap?>(32)
    private val profiles = Recent<JSONObject>(32)
    private val names = Recent<String?>(48)
    private val charts = Recent<List<PrimoTrend>>(1)
    private val classifications = Recent<List<PrimoStanding>>(20)
    private val searchLock = Mutex()
    private val portraitRequests = PortraitRequests<String, Bitmap?>(account.viewModelScope, 1)

    suspend fun matches(races: List<Race>): Map<Long, Map<String, String>> {
        val nickname = account.ranking?.value("nickname") ?: return emptyMap()
        val progress = charts.load(owner, 60_000) { account.progress() }
        val candidates = withContext(Dispatchers.Default) { PrimoRecognition.candidates(races, nickname, progress) }
        val verified = mutableMapOf<Long, Map<String, String>>()
        for (race in races) {
            val session = candidates[race.id] ?: continue
            val rows = optionalPrimo { classifications.load(session) { account.standings(session) } } ?: continue
            val links = PrimoRecognition.members(race, owner, rows)
            if (owner in links.values) verified[race.id] = links
        }
        return verified
    }

    private suspend fun profile(member: String) = profiles.load(member) {
        account.profile(member.takeUnless { it == owner })
    }

    suspend fun resolve(driver: Driver): String? = searchLock.withLock {
        if (driver.anonymous) return null
        val config = account.ranking ?: return null
        val member = names.load(driver.name) {
            val page = account.page(PrimoRecognition.search(config, driver.name), 1)
            PrimoRecognition.published(page, driver.name)
        } ?: return null
        val profile = profile(member)
        member.takeIf { PrimoRecognition.confirms(driver, profile) }
    }

    suspend fun thumbnail(member: String): Bitmap? = portraitRequests.load(member) {
        photos.load(member) photo@{
            val url = profile(member).value("portrait")
                ?: (if (owner == member) account.card().value("portrait") else null)
                ?: return@photo null
            // A broken response must not be cached for three minutes as a missing photo.
            val photo = account.portrait(url) ?: throw IOException("Unreadable pilot portrait")
            withContext(Dispatchers.Default) {
                val scale = 128f / maxOf(photo.width, photo.height)
                if (scale >= 1f) photo else photo.scale(
                    (photo.width * scale).toInt().coerceAtLeast(1), (photo.height * scale).toInt().coerceAtLeast(1), true)
            }
        }
    }

    // Accessed on the UI dispatcher. Check the owner again after every suspended read.
    private inner class Recent<T>(private val limit: Int) {
        private val data = linkedMapOf<String, Pair<Long, T>>()
        suspend fun load(key: String, ttl: Long = 180_000, fetch: suspend () -> T): T {
            check(account.directory === this@PrimoDirectory)
            data[key]?.let { if (SystemClock.elapsedRealtime() - it.first < ttl) return it.second }
            val value = fetch()
            check(account.directory === this@PrimoDirectory)
            data[key] = SystemClock.elapsedRealtime() to value
            if (data.size > limit) data.remove(data.keys.first())
            return value
        }
    }
}
