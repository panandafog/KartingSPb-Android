package com.panandafog.karting

import android.app.Application
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal interface BoxSessionStore {
    fun exists(club: BoxClub): Boolean
    fun remove(club: BoxClub)
    fun renew(club: BoxClub, data: JSONObject)
    fun save(club: BoxClub, data: JSONObject)
    fun load(club: BoxClub): JSONObject
}

internal class DeviceBoxSessionStore(private val app: Application) : BoxSessionStore {
    private fun file(club: BoxClub) = EncryptedSessionFile(app, "box-${club.key}", "karting.activitybox", club.venue)
    override fun exists(club: BoxClub) = file(club).exists()
    @Synchronized override fun remove(club: BoxClub) = file(club).remove()
    @Synchronized override fun renew(club: BoxClub, data: JSONObject) {
        if (exists(club)) save(club, data)
    }
    @Synchronized override fun save(club: BoxClub, data: JSONObject) = file(club).save(data)
    @Synchronized override fun load(club: BoxClub) = file(club).load()
}

// Session state belongs to the UI dispatcher. Each club serializes only its
// own network reads and token rotations; other clubs can load independently.
internal class BoxSessions(
    private val api: ActivityBox,
    private val store: BoxSessionStore,
    private val invalidate: (BoxClub) -> Unit
) {
    private val sessions = mutableStateMapOf<BoxClub, BoxSession>()
    private val pendingRenewals = mutableSetOf<BoxClub>()
    private val needsLogin = mutableStateMapOf<BoxClub, Boolean>()
    private val sessionLocks = api.clubs.associateWith { Mutex() }
    private val temporary = mutableSetOf<BoxClub>()
    private val sessionScopes = mutableStateMapOf<String, Any>()
    var saved by mutableStateOf(api.clubs.filter(store::exists))
        private set

    operator fun get(target: BoxClub?) = sessions[target]
    fun scope(key: String) = sessionScopes[key]
    fun canRestore(target: BoxClub) = target in saved && target !in needsLogin

    fun checkAccount(target: BoxClub, revision: Any?) {
        if (!canRestore(target) || revision !== scope(target.key)) throw CancellationException()
    }

    suspend fun signIn(target: BoxClub, remember: Boolean, login: () -> BoxSession) {
        sessionLocks.getValue(target).withLock {
            val active = withContext(Dispatchers.IO) {
                val session = login()
                require(session.club == target)
                if (remember) store.save(target, session.data) else store.remove(target)
                session
            }
            needsLogin.remove(target)
            dropSession(target)
            if (!remember) temporary.add(target)
            sessions[target] = active
            if (target !in saved) saved = saved + target
        }
    }

    suspend fun recoverLicense(target: BoxClub) {
        sessionLocks.getValue(target).withLock {
            val session = sessions[target] ?: return
            if (session.license != null) return
            val updated = withContext(Dispatchers.IO) { api.recoverLicense(session) }
            if (updated !== session && sessions[target] === session) {
                sessions[target] = updated
                persistRenewal(target, updated)
            }
        }
    }

    // Called under the club lock. A transient storage error must not discard
    // a verified session or block a valid profile read. Never create a file for
    // a temporary login, or resurrect a file removed by sign-out.
    private suspend fun persistRenewal(target: BoxClub, active: BoxSession) {
        if (target in temporary) return
        pendingRenewals.add(target)
        try {
            withContext(Dispatchers.IO) { store.renew(target, active.data) }
            if (sessions[target] === active) pendingRenewals.remove(target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Retry on the next read while this session is still current.
        }
    }

    suspend fun <T, R> authorized(
        target: BoxClub, fetch: (BoxSession) -> T, retryRead: Boolean = false, consume: suspend (T) -> R
    ): R {
        val revision = scope(target.key)
        return sessionLocks.getValue(target).withLock {
            checkAccount(target, revision)
            val session = sessions[target] ?: withContext(Dispatchers.IO) { BoxSession.restore(target, store.load(target)) }
            checkAccount(target, revision)
            sessions[target] = session
            if (target in pendingRenewals) persistRenewal(target, session)
            val (_, value) = try {
                api.withRenewal(session, retryRead, checkSession = { checkAccount(target, revision) }, onRenewed = { renewed ->
                    checkAccount(target, revision)
                    sessions[target] = renewed
                    persistRenewal(target, renewed)
                    checkAccount(target, revision)
                }, fetch = fetch)
            } catch (failure: Rejected) {
                checkAccount(target, revision)
                // Stop queued reads from repeatedly submitting a rejected code.
                // A failed profile GET alone never invalidates a confirmed login.
                if (failure.invalidCode || (failure.status == 401 && session.code == null)) {
                    needsLogin[target] = true
                    dropSession(target)
                }
                throw failure
            }
            checkAccount(target, revision)
            consume(value)
        }
    }

    suspend fun portrait(target: BoxClub, person: String, download: (JSONObject) -> ByteArray = api::portrait): ByteArray {
        val revision = scope(target.key)
        checkAccount(target, revision)
        // A multi-page history or ranking read may hold the club lock for seconds.
        // A known picture route needs no network access to prepare the request.
        val snapshot = sessions[target]?.data
        val call = if (snapshot?.getJSONObject("routes")?.has("person.picture") == true) {
            withContext(Dispatchers.Default) { target.step("portrait", snapshot, person = person) }
        } else {
            authorized(target, { api.portraitRequest(it, person) }) { it }
        }
        checkAccount(target, revision)
        val bytes = try {
            withContext(Dispatchers.IO) { download(call) }
        } catch (e: Rejected) {
            checkAccount(target, revision)
            if (e.status != 401) throw e
            // Retry under the session lock so only one request can renew an expired session.
            authorized(target, { download(api.portraitRequest(it, person)) }) { it }
        }
        checkAccount(target, revision)
        return bytes
    }

    private fun dropSession(target: BoxClub) {
        pendingRenewals.remove(target)
        sessions.remove(target)
        invalidate(target)
        sessionScopes[target.key] = Any()
        temporary.remove(target)
    }

    fun forget(target: BoxClub) {
        store.remove(target)
        needsLogin.remove(target)
        dropSession(target)
        saved = saved - target
    }
}
