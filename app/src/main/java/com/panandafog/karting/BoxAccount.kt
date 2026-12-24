package com.panandafog.karting

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

private class SessionStore(private val app: Application) {
    private fun file(club: BoxClub) = EncryptedSessionFile(app, "box-${club.key}", "karting.activitybox", club.venue)
    fun exists(club: BoxClub) = file(club).exists()
    @Synchronized fun remove(club: BoxClub) = file(club).remove()
    @Synchronized fun renew(club: BoxClub, data: JSONObject) {
        if (exists(club)) save(club, data)
    }
    fun save(club: BoxClub, data: JSONObject) = file(club).save(data)
    fun load(club: BoxClub) = file(club).load()
}

class BoxAccount(app: Application) : AndroidViewModel(app) {
    private val api = ActivityBox(app)
    private val store = SessionStore(app)
    private val profiles = Snapshots<BoxClub, BoxProfile>(4)
    internal val historyPages = Snapshots<BoxClub, List<PersonalRace>>(4, budget = 4000, weight = { it.size })
    internal val schedules = Snapshots<BoxClub, List<ClubDay>>(4)

    private fun invalidate(target: BoxClub) {
        profiles.remove(target)
        historyPages.remove(target)
        schedules.remove(target)
        if (club == target) profile = null
    }

    private val sessions = mutableMapOf<BoxClub, BoxSession>()
    private val sessionLocks = api.clubs.associateWith { Mutex() }
    internal var editor by mutableStateOf<BoxEditor?>(null)
        private set
    private var challenge by mutableStateOf<EmailChallenge?>(null)
    val awaitingCode get() = challenge != null
    var email by mutableStateOf("")
    var emailCode by mutableStateOf("")
    private val sessionScopes = mutableStateMapOf<String, Any>()
    internal fun sessionScope(club: Club) = sessionScopes[club.key]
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
        if (target in saved) {
            profile = profiles[target]
            connect(target)
        }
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
        editor = null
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
                    invalidate(target)
                    profiles[target] = info
                    sessions[target] = session
                    changeEmail()
                    sessionScopes[target.key] = Any()
                    if (target !in saved) saved = saved + target
                    profile = info
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Rejected) {
                if (qr == null && sent == null) invalidate(target)
                error = R.string.rejected
            } catch (_: Exception) {
                error = R.string.box_error
            } finally { busy = false }
        }
    }

    private suspend fun <T> read(target: BoxClub, fetch: (BoxSession) -> T): T {
        return authorized(target, fetch) { it }
    }

    private suspend fun <T, R> authorized(target: BoxClub, fetch: (BoxSession) -> T, consume: suspend (T) -> R): R {
        return sessionLocks.getValue(target).withLock {
            check(target in saved)
            val revision = sessionScopes[target.key]
            val session = sessions[target] ?: withContext(Dispatchers.IO) { BoxSession.restore(target, store.load(target)) }
            if (revision !== sessionScopes[target.key]) throw CancellationException()
            val (active, value) = withContext(Dispatchers.IO) { api.withRenewal(session, fetch) }
            if (revision !== sessionScopes[target.key]) throw CancellationException()
            sessions[target] = active
            if (active !== session) {
                withContext(Dispatchers.IO) { store.renew(target, active.data) }
                if (revision !== sessionScopes[target.key]) throw CancellationException()
            }
            consume(value)
        }
    }

    internal suspend fun hours(target: BoxClub) = read(target, api::hours)
    internal suspend fun membership(target: BoxClub) = read(target, api::membership)
    internal suspend fun messages(target: BoxClub) = read(target, api::messages)

    internal fun editProfile() {
        val current = profile ?: return
        if (!busy && current.editable) editor = BoxEditor(current)
    }

    internal fun choosePhoto(uri: android.net.Uri) {
        val draft = editor ?: return
        if (busy || draft.preparing) return
        draft.preparing = true
        draft.error = null
        viewModelScope.launch {
            try {
                val image = withContext(Dispatchers.IO) {
                    decodePortrait(getApplication<Application>().contentResolver, uri)
                }
                draft.image = image
                draft.crop = PhotoCrop()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                draft.error = R.string.box_photo_error
            } finally { draft.preparing = false }
        }
    }

    internal fun cancelEdit() {
        if (!busy) editor = null
    }

    internal fun saveProfile(book: PilotBook) {
        val target = club ?: return
        val draft = editor ?: return
        val original = profile ?: return
        if (busy || !original.editable || !draft.canSave || book.club.key != target.key) return
        busy = true
        draft.error = null
        viewModelScope.launch {
            var fieldsSaved = false
            suspend fun change(fields: BoxFields? = null, jpeg: ByteArray? = null) {
                authorized(target, { api.prepareEdit(it, original.personId, fields, jpeg) }) { request ->
                    ensureActive()
                    withContext(Dispatchers.IO) { api.submitEdit(target, request) }
                }
            }
            try {
                val fields = draft.fields.trimmed()
                if (fields != draft.saved) {
                    val updated = original.updated(target, fields)
                    change(fields)
                    fieldsSaved = true
                    draft.saved = fields
                    profiles[target] = updated
                    profile = updated
                    book.updateOwner(updated)
                }
                draft.image?.let { source ->
                    val crop = draft.crop
                    val (photo, jpeg) = withContext(Dispatchers.Default) { crop.encode(source) }
                    change(jpeg = jpeg)
                    book.replacePortrait(original.personId, photo)
                }
                editor = null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                draft.error = if (fieldsSaved) R.string.box_partial else R.string.box_save_error
            } finally { busy = false }
        }
    }

    internal fun signedIn(track: Club) = saved.firstOrNull { it.key == track.key }
    internal suspend fun member(target: BoxClub) = profiles.refresh(target) { read(target, api::profile) }
    internal suspend fun rankings(target: BoxClub) = read(target) { api.pilotRecords(it).single() }
    internal suspend fun rankings(target: BoxClub, days: Int) = read(target) { api.periodRecords(it, days) }
    internal suspend fun indexRankings(target: BoxClub, cutoff: Long, plan: Int) =
        read(target) { api.indexRecords(it, cutoff, plan) }
    internal suspend fun raceRankings(target: BoxClub, started: Long) = read(target) { api.pilotRecords(it, started) }
    internal suspend fun personalHistory(target: BoxClub) = read(target, api::rawHistory)
    internal suspend fun portrait(target: BoxClub, person: String) = read(target) { api.portrait(it, person) }

    suspend fun history(target: BoxClub) = read(target, api::history)

    suspend fun results(target: BoxClub, race: PersonalRace) = read(target) { api.results(it, race) }

    fun forget(target: BoxClub) {
        if (busy) return
        store.remove(target)
        sessions.remove(target)
        invalidate(target)
        saved = saved - target
        sessionScopes[target.key] = Any()
        close()
    }
}
