package com.panandafog.karting

import android.app.Application
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private class SessionStore(app: Application) {
    private val dir = app.noBackupFilesDir
    private fun file(club: BoxClub) = AtomicFile(dir.resolve("box-${club.key}"))
    fun exists(club: BoxClub) = file(club).baseFile.exists()
    fun remove(club: BoxClub) = file(club).delete()

    private fun key(): SecretKey {
        val alias = "karting.activitybox"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }

    fun save(club: BoxClub, data: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(club.venue.encodeToByteArray())
        val bytes = cipher.iv + cipher.doFinal(data.toString().encodeToByteArray())
        val target = file(club)
        val out = target.startWrite()
        try {
            out.write(bytes)
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
    }

    fun load(club: BoxClub): JSONObject {
        val bytes = file(club).readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(club.venue.encodeToByteArray())
        return JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }
}

class BoxAccount(app: Application) : AndroidViewModel(app) {
    private val api = ActivityBox(app)
    private val store = SessionStore(app)
    private val sessions = mutableMapOf<BoxClub, BoxSession>()
    private val sessionLocks = api.clubs.associateWith { Mutex() }
    private var challenge by mutableStateOf<EmailChallenge?>(null)
    val awaitingCode get() = challenge != null
    var email by mutableStateOf("")
    var emailCode by mutableStateOf("")
    var sessionRevision by mutableIntStateOf(0)
        private set
    var saved by mutableStateOf(api.clubs.filter(store::exists))
        private set
    var club by mutableStateOf<BoxClub?>(null)
        private set
    var profile by mutableStateOf<BoxProfile?>(null)
        private set
    var pending by mutableStateOf<License?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)
        private set
    var remember by mutableStateOf(true)
    val code get() = sessions[club]?.code
    val license get() = sessions[club]?.license
    val transfer get() = sessions[club]?.transfer

    val clubs get() = api.clubs

    fun select(target: BoxClub) {
        if (busy) return
        close()
        club = target
        if (target in saved) connect(target)
    }

    fun requestCode(target: BoxClub) {
        if (busy || target != club || email.isBlank()) return
        val address = email.trim()
        busy = true
        error = null
        viewModelScope.launch {
            try {
                challenge = withContext(Dispatchers.IO) { api.requestCode(target, address) }
                emailCode = ""
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = R.string.email_failed
            } finally { busy = false }
        }
    }

    fun changeEmail() {
        challenge = null
        emailCode = ""
        error = null
    }

    fun cancelScan() { pending = null }

    fun cameraDenied() { error = R.string.camera_denied }

    fun scan(text: String?) {
        if (busy) return
        val selected = club ?: return
        val value = text?.let { License.parse(it, selected.key) }
        val match = api.clubs.find { it.venue == value?.venue }
        if (match == null) {
            error = R.string.bad_scan
            return
        }
        if (match != selected) {
            error = R.string.wrong_club
            return
        }
        error = null
        pending = value
    }

    fun close() {
        if (busy) return
        club = null
        changeEmail()
        profile = null
        pending = null
        error = null
    }

    fun connect(target: BoxClub, qr: License? = null, confirmEmail: Boolean = false) {
        if (busy || target != club || (qr != null && qr.venue != target.venue)) return
        val sent = if (confirmEmail) challenge?.takeIf { it.session.club == target } ?: return else null
        busy = true
        pending = null
        error = null
        val input = emailCode
        val persist = remember
        viewModelScope.launch {
            try {
                if (qr == null && sent == null) {
                    profile = member(target)
                    return@launch
                }
                sessionLocks.getValue(target).withLock {
                    val (session, info) = withContext(Dispatchers.IO) {
                        val active = if (sent != null) api.confirmEmail(target, sent, input)
                            else api.login(target, checkNotNull(qr))
                        val result = api.profile(active)
                        if (persist) store.save(target, active.data) else store.remove(target)
                        active to result
                    }
                    sessions[target] = session
                    changeEmail()
                    sessionRevision++
                    if (target !in saved) saved = saved + target
                    profile = info
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Rejected) {
                error = R.string.rejected
            } catch (_: Exception) {
                error = R.string.box_error
            } finally { busy = false }
        }
    }

    // Timing works with a guest session. Cache only the public socket settings.
    private val endpoints = mutableMapOf<Club, LiveEndpoint>()

    internal suspend fun liveEndpoint(club: Club): LiveEndpoint {
        endpoints[club]?.let { return it }
        val target = clubs.first { it.key == club.key }
        val endpoint = withContext(Dispatchers.IO) { api.liveEndpoint(api.start(target)) }
        endpoints[club] = endpoint
        return endpoint
    }

    internal fun invalidateLive(club: Club) { endpoints.remove(club) }

    private suspend fun <T> read(target: BoxClub, fetch: (BoxSession) -> T): T {
        return sessionLocks.getValue(target).withLock {
            check(target in saved)
            val revision = sessionRevision
            val session = sessions[target] ?: withContext(Dispatchers.IO) { BoxSession.restore(target, store.load(target)) }
            if (revision != sessionRevision) throw CancellationException()
            val (active, value) = withContext(Dispatchers.IO) { api.withRenewal(session, fetch) }
            if (revision != sessionRevision) throw CancellationException()
            sessions[target] = active
            if (active !== session && store.exists(target)) store.save(target, active.data)
            value
        }
    }

    internal fun signedIn(track: Club) = saved.firstOrNull { it.key == track.key }
    internal suspend fun member(target: BoxClub) = read(target, api::profile)
    internal suspend fun rankings(target: BoxClub) = read(target) { api.pilotRecords(it).single() }
    internal suspend fun raceRankings(target: BoxClub, started: Long) = read(target) { api.pilotRecords(it, started) }
    internal suspend fun personalHistory(target: BoxClub) = read(target, api::rawHistory)
    internal suspend fun portrait(target: BoxClub, person: String) = read(target) { api.portrait(it, person) }

    suspend fun history(target: BoxClub) = read(target, api::history)

    suspend fun results(target: BoxClub, race: PersonalRace) = read(target) { api.results(it, race) }

    fun forget(target: BoxClub) {
        if (busy) return
        store.remove(target)
        sessions.remove(target)
        saved = saved - target
        sessionRevision++
        close()
    }
}
