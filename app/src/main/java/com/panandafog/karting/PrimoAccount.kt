package com.panandafog.karting

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal class PrimoAccount(app: Application) : AndroidViewModel(app) {
    private val file = EncryptedSessionFile(app, "primo-session", "karting.primo", "primo")
    private val session = PrimoSession(object : PrimoStorage {
        override fun read() = if (file.exists()) file.load() else null
        override fun write(data: JSONObject?) {
            if (data == null) file.remove() else file.save(data)
        }
    })
    private val lock = Mutex()
    var ranking by mutableStateOf<JSONObject?>(null)
        private set
    var pilot by mutableStateOf<PrimoPilot?>(null)
        private set
    var directory by mutableStateOf<PrimoDirectory?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set
    var saved by mutableStateOf(file.exists())
        private set

    private suspend fun <T> access(scope: PrimoDirectory? = directory, block: suspend PrimoSession.() -> T): T = lock.withLock {
        // A request queued before sign-out must not run with the next member's cookies.
        if (scope !== directory) throw CancellationException()
        try {
            withContext(Dispatchers.IO) { session.block() }
        } catch (e: PrimoDenied) {
            error = R.string.primo_denied
            throw e
        } finally {
            val previousMember = ranking?.value("memberID")
            val currentMember = session.ranking?.value("memberID")
            if (previousMember != currentMember && previousMember != null || saved && !file.exists()) {
                WidgetStore.invalidate(getApplication(), Club.PRIMO)
            }
            if (previousMember != currentMember) {
                directory = session.ranking?.value("memberID")?.let { PrimoDirectory(this@PrimoAccount, it) }
            }
            val member = session.ranking?.value("memberID")
            val nickname = session.ranking?.value("nickname")
            if (pilot?.member != member || pilot?.nickname != nickname) {
                val previous = pilot
                pilot = if (member != null && nickname != null) PrimoPilot(member, nickname) else null
                if (previous != null) RaceAssistant.active?.takeIf { it.owner === previous }?.end()
            }
            ranking = session.ranking
            saved = file.exists()
        }
    }

    private fun update(action: suspend PrimoSession.() -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                access(block = action)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (error == null) error = R.string.primo_error
            } finally { busy = false }
        }
    }

    fun restore() {
        if (ranking == null && saved) update { this.restore() }
    }

    // Widget jobs share this session and its lock with the visible profile.
    internal suspend fun restoreForWidget() {
        if (directory == null && saved) access { if (ranking == null) restore() }
    }

    fun login(email: String, password: String, remember: Boolean) = update {
        signIn(email.trim(), password, remember)
        withContext(Dispatchers.Main.immediate) { WidgetStore.invalidate(getApplication(), Club.PRIMO) }
    }
    fun logout() = update { signOut() }
    suspend fun profile(member: String?): JSONObject {
        val scope = directory ?: throw PrimoExpired()
        return scope.profilePages.refresh(PrimoProfileKey(member)) {
            access(scope) { this.profile(member) }
        }
    }
    suspend fun card() = access { this.card() }
    suspend fun cabinetCookies(scope: PrimoDirectory) = access(scope) { this.cabinetCookies() }
    suspend fun page(filters: JSONObject, start: Int) = access { this.page(filters, start) }
    suspend fun history(profile: JSONObject, start: Int): PrimoHistory {
        val scope = directory
        val result = access { this.history(profile, start) }
        if (start == 1 && scope != null && directory === scope) scope.historyPage[Unit] = result
        return result
    }
    suspend fun standings(id: String) = access { this.standings(id) }
    suspend fun progress(): List<PrimoTrend> {
        val scope = directory ?: throw PrimoExpired()
        return scope.progressSeries.refresh(Unit) { access(scope) { this.progress() } }
    }
    suspend fun roster(id: String) = access { this.roster(id) }
    suspend fun laps(id: String, pilot: PrimoParticipant) = access { this.laps(id, pilot) }
    suspend fun portrait(url: String) = access {
        val data = photo(url)
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true; inSampleSize = 1 }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) options.inSampleSize *= 2
        options.inJustDecodeBounds = false
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }
}
