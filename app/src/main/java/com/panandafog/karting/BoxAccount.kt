package com.panandafog.karting

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*

class BoxAccount(app: Application) : AndroidViewModel(app) {
    private val api = ActivityBox(app)
    private val store = DeviceBoxSessionStore(app)
    private val sessions = BoxSessions(api, store, ::invalidate)
    private val logins = BoxLogins(app)
    init { viewModelScope.launch(Dispatchers.IO) { removeOldShares(app) } }
    private val profiles = Snapshots<BoxClub, BoxProfile>(4)
    internal val historyPages = Snapshots<BoxClub, List<PersonalRace>>(4, budget = 4000, weight = { it.size })
    internal val schedules = Snapshots<BoxClub, List<ClubDay>>(4)

    private fun invalidate(target: BoxClub) {
        Club.entries.firstOrNull { it.key == target.key }?.let { WidgetStore.invalidate(getApplication(), it) }
        profiles.remove(target)
        historyPages.remove(target)
        schedules.remove(target)
        if (club == target) {
            profile = null
            editor = null
            if (target in saved && !canRestore(target)) error = R.string.rejected
        }
    }

    internal var editor by mutableStateOf<BoxEditor?>(null)
        private set
    private var challenge by mutableStateOf<EmailChallenge?>(null)
    val awaitingCode get() = challenge != null
    var email by mutableStateOf("")
        private set
    var emailCode by mutableStateOf("")
    private var hints by mutableStateOf<BoxLoginHints?>(null)
    private var rejectedCode by mutableStateOf<String?>(null)
    private val login get() = club?.let { hints?.match(it, email) }
    val hasCode get() = login != null
    val canSignIn get() = if (awaitingCode) emailCode.isNotBlank() else login?.canSubmit(emailCode, rejectedCode) == true
    val usingSavedCode get() = !awaitingCode && canSignIn && login?.code == emailCode.trim().lowercase()
    internal fun sessionScope(club: Club) = sessions.scope(club.key)
    val saved get() = sessions.saved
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
        profile = profiles[target]
        busy = true
        viewModelScope.launch {
            try {
                hints = withContext(Dispatchers.IO) {
                    // Upgrade remembered email sessions from builds that only saved the active login.
                    val remembered = clubs.mapNotNull { other ->
                        if (!store.exists(other)) null else runCatching {
                            SavedBoxLogin.fromSession(other, store.load(other))
                        }.getOrNull()
                    }
                    val existing = remembered.firstOrNull { it.venue == target.venue }
                    if (existing != null && logins.read(target).none { it.email == existing.email }) {
                        logins.remember(target, existing)
                    }
                    val other = remembered.filter { it.venue != target.venue }.maxByOrNull { it.confirmed }
                    BoxLoginHints.forClub(target, logins.read(target), other?.email)
                }
                enterEmail(hints?.email.orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = R.string.box_storage_error
            } finally { busy = false }
            if (canRestore(target)) connect(target)
            else if (target in saved) error = R.string.rejected
        }
    }

    fun enterEmail(value: String) {
        if (awaitingCode) return
        email = value
        emailCode = login?.code.orEmpty()
        rejectedCode = null
        error = null
    }

    fun forgetCode() {
        val target = club ?: return
        val savedLogin = login ?: return
        if (busy || target in saved) return
        busy = true
        viewModelScope.launch {
            try {
                hints = withContext(Dispatchers.IO) {
                    logins.forget(target, savedLogin.email)
                    BoxLoginHints.forClub(target, logins.read(target), null)
                }
                changeEmail()
                enterEmail(hints?.email.orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = R.string.box_storage_error
            } finally { busy = false }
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
        emailCode = login?.code?.takeUnless { it == rejectedCode }.orEmpty()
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
        hints = null
        email = ""
        rejectedCode = null
        changeEmail()
        profile = null
        pending = null
        error = null
    }

    fun connect(target: BoxClub, qr: License? = null, confirmEmail: Boolean = false) {
        if (busy || target != club || (qr != null && qr.venue != target.venue)) return
        val sent = if (confirmEmail) challenge?.takeIf { it.session.club == target } else null
        val reuse = if (confirmEmail && sent == null) login?.takeIf { it.canSubmit(emailCode, rejectedCode) } ?: return else null
        busy = true
        pending = null
        error = null
        val input = emailCode
        val persist = remember
        viewModelScope.launch {
            try {
                if (qr != null || confirmEmail) {
                    sessions.signIn(target, persist) {
                        val active = when {
                            sent != null -> api.confirmEmail(target, sent, input)
                            reuse != null -> api.signInSaved(target, reuse, input)
                            else -> api.login(target, checkNotNull(qr))
                        }
                        val verified = SavedBoxLogin.fromSession(target, active.data)
                        if (verified != null) {
                            if (persist) logins.remember(target, verified) else logins.forget(target, verified.email)
                        }
                        active
                    }
                    hints = null
                    email = ""
                    changeEmail()
                }
                profile = member(target)
                viewModelScope.launch { sessions.recoverLicense(target) }
            } catch (e: CancellationException) {
                throw e
            } catch (failure: Rejected) {
                if (failure.invalidCode || target in saved && !canRestore(target)) {
                    if (reuse != null) rejectedCode = input.trim().lowercase()
                    error = R.string.rejected
                } else error = R.string.box_error
            } catch (_: Exception) {
                error = R.string.box_error
            } finally { busy = false }
        }
    }

    private suspend fun <T> read(target: BoxClub, fetch: (BoxSession) -> T): T {
        return sessions.authorized(target, fetch) { it }
    }

    internal suspend fun hours(target: BoxClub) = read(target, api::hours)
    internal suspend fun membership(target: BoxClub) = read(target, api::membership)
    internal suspend fun messages(target: BoxClub) = read(target, api::messages)
    internal suspend fun orders(target: BoxClub) = read(target, api::orders)
    internal suspend fun receipt(bill: ClubBill) = read(bill.club) { api.receipt(it, bill) }
    internal suspend fun raceCards(target: BoxClub, race: PersonalRace) = read(target) { api.raceCards(it, race) }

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
                sessions.authorized(target, { api.prepareEdit(it, original.personId, fields, jpeg) }) { request ->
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

    internal fun canRestore(target: BoxClub) = sessions.canRestore(target)
    internal fun remembered(target: BoxClub) = store.exists(target)
    internal fun signedIn(track: Club) = saved.firstOrNull { it.key == track.key && canRestore(it) }
    internal fun cachedMember(target: BoxClub) = profiles[target]
    internal suspend fun member(target: BoxClub) = profiles.refresh(target) {
        sessions.authorized(target, api::profile, retryRead = true) { it }
    }
    internal suspend fun rankings(target: BoxClub) = read(target) { api.pilotRecords(it).single() }
    internal suspend fun rankings(target: BoxClub, days: Int) = read(target) { api.periodRecords(it, days) }
    internal suspend fun directorySettings(target: BoxClub) = read(target, api::directorySettings)
    internal suspend fun directoryRecords(target: BoxClub, settings: String, slice: DirectorySlice, cutoff: Long) =
        read(target) { api.directoryRecords(it, settings, slice, cutoff) }
    internal suspend fun indexRankings(target: BoxClub, cutoff: Long, plan: Int) =
        read(target) { api.indexRecords(it, cutoff, plan) }
    internal suspend fun raceRankings(target: BoxClub, started: Long) = read(target) { api.pilotRecords(it, started) }
    internal suspend fun personalHistory(target: BoxClub) = read(target, api::rawHistory)
    internal suspend fun visitRankings(target: BoxClub, start: Long): List<String> {
        val context = currentCoroutineContext()
        return read(target) { api.visitRecords(it, start) { context.ensureActive() } }
    }
    internal suspend fun protocolRankings(target: BoxClub, start: Long, end: Long, race: String?, preceding: Boolean = false): List<String> {
        val context = currentCoroutineContext()
        return read(target) { api.raceRecords(it, start, end, race, preceding) { context.ensureActive() } }
    }

    // Serialize only session access. The prepared GET has no mutable session data.
    internal suspend fun portrait(target: BoxClub, person: String): ByteArray {
        val revision = sessions.scope(target.key)
        val call = read(target) { api.portraitRequest(it, person) }
        sessions.checkAccount(target, revision)
        val bytes = try {
            withContext(Dispatchers.IO) { api.portrait(call) }
        } catch (e: Rejected) {
            sessions.checkAccount(target, revision)
            if (e.status != 401) throw e
            // Retry under the session lock so only one request can renew an expired session.
            read(target) { api.portrait(api.portraitRequest(it, person)) }
        }
        sessions.checkAccount(target, revision)
        return bytes
    }

    suspend fun history(target: BoxClub) = read(target, api::history)

    internal suspend fun searchRoster(target: BoxClub, race: String) = read(target) { api.searchRoster(it, race) }

    suspend fun results(target: BoxClub, race: PersonalRace) = read(target) { api.results(it, race) }

    fun forget(target: BoxClub) {
        if (busy) return
        sessions.forget(target)
        close()
    }
}
