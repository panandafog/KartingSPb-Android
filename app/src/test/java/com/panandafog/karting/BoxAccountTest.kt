package com.panandafog.karting

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BoxAccountTest {
    private val config = JSONObject().apply {
        for (key in listOf("premium", "narvskaya", "revo", "pulkovo")) {
            put(key, JSONObject().put("venue", key).put("server", "backend.sms-timing.com").put("message", "a+b"))
        }
    }

    private val catalogue = """
        {"version":"1","features":[
         {"name":"device","actions":[{"name":"token","method":"GET","url":"api/device/{clientKey}"}]},
         {"name":"login","actions":[{"name":"basicLogin","method":"POST","url":"api/login/{clientKey}"}]},
         {"name":"ranking","actions":[{"name":"settingsV2","method":"GET","url":"api/settings/{clientKey}"},
            {"name":"recordsV2","method":"GET","url":"api/records/{clientKey}"}]},
         {"name":"dashboard","actions":[{"name":"dataV7","method":"GET","url":"api/dashboard/{clientKey}"}]},
         {"name":"inbox","actions":[{"name":"messages","method":"GET","url":"api/inbox/{clientKey}"}]},
         {"name":"orders","actions":[{"name":"listV2","method":"GET","url":"api/orders/{clientKey}"},
            {"name":"downloadReceipt","method":"POST","url":"api/pdf/{clientKey}"}]},
         {"name":"activity-history","actions":[{"name":"activity-results","method":"GET","url":"api/share/{clientKey}"}]},
         {"name":"person","actions":[
            {"name":"hasPerson","method":"GET","url":"api/status-person/{clientKey}"},
            {"name":"hasValidMembershipsV2","method":"GET","url":"api/status/{clientKey}"},
            {"name":"setProfile","method":"POST","url":"api/edit/{clientKey}"},
            {"name":"setPicture","method":"POST","url":"api/upload/{clientKey}"},
            {"name":"profile","method":"GET","url":"api/profile/{clientKey}"},
            {"name":"picture","method":"GET","url":"api/picture/{clientKey}"}]}]}
    """
    private val posts = mutableListOf<JSONObject>()
    @Test fun readingGuestCatalogueDoesNotRegisterADeviceOrSignIn() {
        val calls = mutableListOf<String>()
        val client = ActivityBox(config) { call ->
            val path = URI(call.getString("url")).path
            calls += path
            when (path) {
                "/api/connectioninfo/encrypted" ->
                    """{"ServiceAddress":"mobile-api1.sms-timing.com","AccessToken":"fixture","ClientKey":"premium"}"""
                "/api/features/version/premium" -> catalogue
                else -> error("Unexpected request")
            }
        }
        val session = client.guestCatalogue(client.clubs.single { it.key == "premium" })
        check(calls.size == 2 && session.has("ranking.recordsV2") && !session.has("livetiming.settings"))
    }

    private var editAllowed = true
    private var logins = 0
    private var accepted = true
    private var statusTag = "verified01"
    private val api = ActivityBox(config) { call ->
        val url = URI(call.getString("url"))
        when (url.path) {
            "/api/connectioninfo/encrypted" -> {
                check(url.rawQuery.contains("message=a%2Bb"))
                """{"ServiceAddress":"mobile-api1.sms-timing.com","AccessToken":"fixture","ClientKey":"premium"}"""
            }
            "/api/features/version/premium" -> catalogue
            "/api/device/premium" -> {
                check(url.query.contains("os=2&kind=1"))
                "\"device\""
            }
            "/api/login/premium" -> {
                logins++
                check(call.getString("method") == "POST")
                check(call.getJSONObject("headers").getString("X-Fast-DeviceToken") == "device")
                val body = JSONObject(call.getString("body"))
                java.util.UUID.fromString(body.getString("fallbackTag"))
                val input = body.getString("userInput")
                if (input == "driver@example.org") {
                    check(url.query.contains("locale=ru"))
                    """{"loggedIn":false}"""
                } else {
                    check(input == "sample11" && url.query.contains("defaultTemplate=true"))
                    """{"loggedIn":$accepted,"tag":"test0001"}"""
                }
            }
            "/api/settings/premium" -> """{"resources":[{"id":"race","scoregroups":[{"id":"group"}]}]}"""
            "/api/records/premium" -> {
                check(url.query.contains("rscId=race") && url.query.contains("scgId=group"))
                url.query
            }
            "/api/profile/premium" -> """{"personId":63000000000000001,"name":"Lee Test","firstName":"Lee","alias":"R","finishedRaces":7,
                "allowEdit":$editAllowed,"memberSince":"2025-01-02","latestRace":"2026-03-01T22:04:00Z",
                "firstPlaces":3,"secondPlaces":0,"thirdPlaces":1,"memberships":[{"name":"Club","expires":"2027-01-02"}]}"""
            "/api/dashboard/premium" -> {
                check(url.query == "deviceLoginState=1")
                """[{"kind":17,"data":null},{"kind":3,"data":{"closed":"Closed","days":[
                  {"day":"Mon","isCurrent":true,"value":"10:00–21:00"},{"day":"Tue"}]}}]"""
            }
            "/api/status/premium" -> """{"hasMembership":true}"""
            "/api/status-person/premium" -> {
                check(url.query.startsWith("fallbackTag="))
                java.util.UUID.fromString(url.query.substringAfter("="))
                """{"hasPerson":$accepted,"tag":"$statusTag","loginCode":"sample11"}"""
            }
            "/api/orders/premium" -> """[{"displayName":"Older","orderDate":"2025-01-02"},
                {"displayName":"Race","orderDate":"2026-03-01T22:04:00Z","bills":[{"id":"abc","number":"23"},{"id":""}]}]"""
            "/api/share/premium" -> {
                check(url.query == "sessionId=r-1")
                """{"text":"Race results","images":["Y2FyZA==","!",""]}"""
            }
            "/api/inbox/premium" -> """[{"title":"Test","date":"2026-03-01T22:04:00Z","isRead":false},{"text":"Info"}]"""
            "/api/edit/premium", "/api/upload/premium" -> {
                check(call.getString("method") == "POST")
                posts.add(call)
                accepted.toString()
            }
            else -> error("Unexpected call")
        }
    }
    private val club = api.clubs.first { it.key == "premium" }
    private val qr = checkNotNull(License.parse("KartingSPb:login:1:premium:SAMPLE11", club.key))

    @Test fun dashboardUsesClubAndRecognizesClosedDays() {
        val session = api.login(club, qr)
        session.data.getJSONObject("routes").remove("dashboard.dataV7")
        val days = api.hours(session)
        check(days == listOf(ClubDay("Mon", "10:00–21:00", true), ClubDay("Tue", "Closed", false)))
    }

    @Test fun profileDetailsAndLegacyRoutes() {
        val session = api.login(club, qr)
        val info = api.profile(session)
        check(info.first == 3 && info.second == 0 && info.third == 1 && info.editable)
        check(info.latest == "02.03.2026" && info.since == "02.01.2025")
        check(info.memberships.single().expires == "02.01.2027")
        session.data.getJSONObject("routes").remove("inbox.messages")
        val messages = api.messages(session)
        check(messages.first().unread && messages.first().date == "02.03.2026  01:04")
        check(messages.last().text == "Info" && !messages.last().unread)
        check(api.membership(session))
    }

    @Test fun editRequiresOwnerPermissionAndOneChange() {
        val session = api.login(club, qr)
        val profile = api.profile(session)
        val fields = profile.fields.copy(alias = "  Driver  ")
        check(runCatching { api.prepareEdit(session, "2", fields, null) }.isFailure)
        check(runCatching { api.prepareEdit(session, profile.personId, null, null) }.isFailure)
        editAllowed = false
        check(runCatching { api.prepareEdit(session, profile.personId, fields, null) }.isFailure)
        check(runCatching { api.prepareEdit(session, profile.personId, null, byteArrayOf(-1, -40, -1, -39)) }.isFailure)
        check(posts.isEmpty())
    }

    @Test fun editsAndPhotoResponsesAreIndependent() {
        val session = api.login(club, qr)
        val profile = api.profile(session)
        val fields = profile.fields.copy(alias = "  Driver  ")
        api.submitEdit(club, api.prepareEdit(session, profile.personId, fields, null))
        val data = JSONObject(posts.single().getString("body"))
        check(data.length() == 3 && data.getString("alias") == "Driver" && data.getString("firstName") == "Lee")
        val jpeg = byteArrayOf(-1, -40, -1, -39)
        val upload = api.prepareEdit(session, profile.personId, null, jpeg)
        check(upload.getJSONObject("headers").getString("Content-Type") == "application/octet-stream")
        check(java.util.Base64.getDecoder().decode(upload.getString("upload")).contentEquals(jpeg))
        accepted = false
        check(runCatching { api.submitEdit(club, upload) }.isFailure)
        check(posts.size == 2 && logins == 1)
    }

    @Test fun cropKeepsSquareInsidePortraitAndLandscape() {
        check(PhotoCrop().square(800, 600) == PhotoCrop.Square(100, 0, 600))
        val top = PhotoCrop().move(600, 800, 2f, 4f, 4f, 0.5f, 0.5f)
        check(top.square(600, 800) == PhotoCrop.Square(0, 0, 300))
        val bottom = top.move(600, 800, 1f, -4f, -4f, 0.5f, 0.5f)
        check(bottom.square(600, 800) == PhotoCrop.Square(300, 500, 300))
        check(bottom.move(600, 800, 0.1f, 0f, 0f, 0.5f, 0.5f).square(600, 800).side == 600)
    }

    @Test fun raceAndPortraitRequests() {
        val session = api.login(club, qr)
        val day = api.periodRecords(session, 1, 14 * 86400L)
        check("sorting=0" in day && "startDate=1970-01-14T00:00:00" in day && "endDate=1970-01-15T00:00:00" in day)
        check("startDate=1970-01-08T00:00:00" in api.periodRecords(session, 7, 14 * 86400L))
        check("startDate=1970-01-01T00:00:00" in api.periodRecords(session, 14, 14 * 86400L))
        check(runCatching { api.periodRecords(session, 30) }.isFailure)
        val settings = api.directorySettings(session)
        val yearly = api.directoryRecords(session, settings, DirectorySlice(DirectoryWindow.YEAR), 365 * 86400L)
        check("startDate=1970-01-01T00:00:00" in yearly && "endDate=1970-10-03T00:00:00" in yearly)
        val points = api.directoryRecords(session, settings, DirectorySlice(DirectoryWindow.ALL, true), 365 * 86400L)
        check("sorting=1" in points && "startDate=" !in points)
        val requests = api.pilotRecords(session, 7200)
        check(requests[0].contains("startDate=1970-01-01T01:59:00"))
        check(requests[1].contains("startDate=1970-01-01T00:59:00"))
        check(requests.size == 4 && requests.take(2).all { "sorting=0" in it })
        check(requests.drop(2).all { "sorting=1" in it })
        val weekly = api.indexRecords(session, 14 * 86400L, 0)
        check(weekly.size == 3 && "startDate=1970-01-08T00:00:00" in weekly.first())
        check("sorting=1" in weekly.last() && "startDate=1970-01-01T00:00:00" in weekly.last())
        val segmented = api.indexRecords(session, 14 * 86400L, 1)
        check(segmented.all { "sorting=1" in it } && "startDate=1970-01-11T00:00:00" in segmented.first())
        check(api.indexRecords(session, 14 * 86400L, 2).count { "sorting=0" in it } == 2)
        val photo = club.step("portrait", session.data, person = "63000000000000001")
        check(URI(photo.getString("url")).query.contains("personId=63000000000000001"))
        check(runCatching { club.step("portrait", session.data, person = "0") }.isFailure)
    }

    @Test fun portraitLookupsCoverBothRaceWindowsAndTheLocalDayForEveryScoreGroup() {
        val session = api.login(club, qr)
        val calls = api.raceRecords(session, 7200, 7800, null)
        check(calls.size == 6)
        check(calls[0].contains("startDate=1970-01-01T01:58:00") && calls[0].contains("endDate=1970-01-01T02:12:00"))
        check(calls[2].contains("startDate=1970-01-01T00:58:00") && calls[2].contains("endDate=1970-01-01T01:12:00"))
        check(calls[4].contains("startDate=1969-12-31T21:00:00") && calls[4].contains("endDate=1970-01-01T21:00:00"))
        check(calls.count { "sorting=1" in it } == 3)
        val resources = """{"resources":[{"id":"other"},{"id":"track","scoregroups":[{"id":"a"},{"id":"b"}]}]}"""
        fun plan(id: String?) = club.step("raceQueries", session.data, resources, started = 7200,
            periodEnd = 7800, action = id).getJSONArray("calls").objects().map { it.getString("url") }
        check(runCatching { plan(null) }.isFailure)
        check(plan("track").size == 12 && plan("track").all { "rscId=track" in it })
    }

    @Test fun calendarPortraitLookupUsesThreeShortSlotsAndDoesNotGuessTheResource() {
        val session = api.login(club, qr)
        val slots = api.raceRecords(session, 7200, 7200, null, preceding = true)
        check(slots.size == 12 && slots.count { "sorting=1" in it } == 6)
        check(slots.first().contains("startDate=1970-01-01T01:45:00"))
        check(slots.last().contains("startDate=1970-01-01T00:30:00"))
        val visits = api.visitRecords(session, 7200)
        check(visits.size == 6 && visits.count { "sorting=1" in it } == 3)
        check(visits[0].contains("startDate=1970-01-01T01:00:00") && visits[0].contains("endDate=1970-01-01T01:30:00"))
        check(visits[2].contains("startDate=1970-01-01T01:30:00") && visits[2].contains("endDate=1970-01-01T02:00:00"))
        check(visits[4].contains("startDate=1970-01-01T02:00:00") && visits[4].contains("endDate=1970-01-01T02:30:00"))
        val resources = """{"resources":[{"id":"other"},{"id":"track"}]}"""
        check(runCatching { club.step("visitQueries", session.data, resources, started = 7200) }.isFailure)
    }

    @Test fun emailChallengeAndRenewalStayInClub() = runBlocking {
        val sent = api.requestCode(club, " DRIVER@example.org ")
        val other = api.clubs.first { it.key == "revo" }
        check(runCatching { api.confirmEmail(other, sent, "sample11") }.isFailure && logins == 1)
        val session = api.confirmEmail(club, sent, " SAMPLE11 ")
        check(logins == 2 && !session.data.has("scannedCode"))
        val restored = BoxSession.restore(club, JSONObject(session.data.toString()))
        check(restored.code == qr.code && restored.transfer == "KartingSPb:login:1:premium:sample11")
        val (fresh, _) = api.withRenewal(restored) {
            if (it === restored) throw Rejected(401)
            api.profile(it)
        }
        check(logins == 3 && fresh.code == restored.code)
        check(fresh.data.getJSONObject("signInAddress").getString("email") == "driver@example.org")
    }

    @Test fun ordersAndPdfStayInSelectedClub() {
        val session = api.login(club, qr)
        session.data.getJSONObject("routes").remove("orders.listV2")
        val orders = api.orders(session)
        check(orders.last().bills.isEmpty() && orders.first().date == "02.03.2026  01:04")
        val bill = orders.first().bills.single()
        check(bill.number == "23")
        val pdf = "%PDF-1.6".encodeToByteArray()
        val result = api.receipt(session, bill) {
            check(URI(it.getString("url")).path == "/api/pdf/premium")
            check(it.getString("method") == "POST" && it.getString("body") == """["abc"]""")
            check(it.getJSONObject("headers").getString("Accept") == "application/pdf")
            pdf
        }
        check(result.contentEquals(pdf))
        check(runCatching { api.receipt(session, bill) { "<html>".encodeToByteArray() } }.exceptionOrNull() is IOException)
        val wrongClub = ClubBill(api.clubs.first { it != club }, "abc", null)
        check(runCatching { api.receipt(session, wrongClub) { pdf } }.isFailure)
    }

    @Test fun personalRaceCardsKeepTextAndSkipInvalidImages() {
        val cards = api.raceCards(api.login(club, qr), PersonalRace("r-1", null, "", null, null))
        check(cards.text == "Race results" && cards.images.single().decodeToString() == "card")
        check(RaceCards(JSONObject()).images.isEmpty())
    }

    @Test fun editingAnOldCodeSendsOnlyTheReplacementToTheSameVenue() {
        val saved = SavedBoxLogin(club.venue, "driver@example.org", "expired1", 1)
        check(!saved.canSubmit("  ", null) && !saved.canSubmit(" EXPIRED1 ", "expired1"))
        check(saved.canSubmit(" SAMPLE11 ", "expired1"))
        val session = api.signInSaved(club, saved, " SAMPLE11 ")
        check(session.code == "sample11" && logins == 1 && saved.code == "expired1")
        check(SavedBoxLogin.fromSession(club, session.data)?.code == "sample11")
    }

    @Test fun savedCodeOnlyMatchesTheConfirmedEmailAndVenue() {
        val sent = api.requestCode(club, " DRIVER@example.org ")
        val session = api.confirmEmail(club, sent, " SAMPLE11 ")
        val saved = checkNotNull(SavedBoxLogin.fromSession(club, session.data))
        val other = api.clubs.first { it != club }
        val hints = BoxLoginHints.forClub(club, listOf(saved), "other@example.org")
        check(hints.email == "driver@example.org" && hints.match(club, " DRIVER@example.org ") === saved)
        check(hints.match(club, "other@example.org") == null)
        val suggested = BoxLoginHints.forClub(other, listOf(saved), hints.email)
        check(suggested.email == hints.email && suggested.match(other, suggested.email) == null)
        check(runCatching { api.signInSaved(other, saved) }.isFailure && logins == 2)
        val result = api.signInSaved(club, saved)
        check(logins == 3 && result.code == saved.code && !result.data.has("scannedCode"))
        check(SavedBoxLogin.fromSession(club, api.login(club, qr).data) == null)
        accepted = false
        check(runCatching { api.signInSaved(club, saved) }.exceptionOrNull() is Rejected && logins == 5)
    }

    @Test fun licenseRecoveryRequiresAConfirmedTagAndPreservesLoginCode() {
        val session = api.login(club, qr)
        session.data.remove("raceLicenseTag")
        val missing = BoxSession.restore(club, session.data)
        check(missing.license == null)
        accepted = false
        check(api.recoverLicense(missing) === missing)
        accepted = true
        val recovered = api.recoverLicense(missing)
        check(recovered.license?.contains("verified01") == true && recovered.code == qr.code)
        check(api.recoverLicense(recovered) === recovered)
    }

    @Test fun upgradesLegacyCodeToLicenseWithoutSigningInAgain() {
        val old = api.login(club, qr).data
        old.remove("shortTagConfirmed")
        old.put("raceLicenseTag", qr.code)
        val session = BoxSession.restore(club, old)
        check(session.license == null && session.code == qr.code)
        statusTag = "00000000-0000-4000-8000-000000000abc"
        val recovered = api.recoverLicense(session)
        val restored = BoxSession.restore(club, recovered.data)
        check(restored.license == """https://smstim.in?["premium","$statusTag"]""")
        check(restored.code == qr.code && restored.transfer == "KartingSPb:login:1:premium:sample11")
        check(api.recoverLicense(restored) === restored && logins == 1)
    }

    @Test fun loginRestoreAndClubIsolation() {
        val other = api.clubs.first { it.key == "revo" }
        check(runCatching { api.login(other, qr) }.isFailure && logins == 0)
        val session = api.login(club, qr)
        val restored = BoxSession.restore(club, JSONObject(session.data.toString()))
        check(restored.code == qr.code)
        check(restored.license == """https://smstim.in?["premium","test0001"]""")
        check(restored.transfer == "KartingSPb:login:1:premium:sample11")
        check(runCatching { BoxSession.restore(other, session.data) }.isFailure)
        val profile = api.profile(restored)
        check(profile.personId == "63000000000000001" && profile.name == "Lee Test" && profile.races == 7)
        check(logins == 1)
    }

    @Test fun readLegacySession() {
        val saved = JSONObject("""{"host":"mobile-api1.sms-timing.com","version":"1","access":"fixture","device":"device",
            "person.profile":"api/profile/premium","code":"sample11","tag":"test0001"}""")
        val session = BoxSession.restore(club, saved)
        check(api.profile(session).alias == "R")
        check(session.code == qr.code && session.license == null && logins == 0)
        check(runCatching { BoxSession.restore(api.clubs.first { it.key == "revo" }, saved) }.isFailure)
    }

    private class Store : BoxSessionStore {
        private val data = mutableMapOf<BoxClub, String>()
        var failWrites = false
        var renewals = 0
        override fun exists(club: BoxClub) = club in data
        override fun remove(club: BoxClub) { data.remove(club) }
        override fun load(club: BoxClub) = JSONObject(data.getValue(club))
        override fun save(club: BoxClub, data: JSONObject) {
            if (failWrites) throw IOException("storage unavailable")
            this.data[club] = data.toString()
        }
        override fun renew(club: BoxClub, data: JSONObject) {
            renewals++
            if (exists(club)) save(club, data)
        }
    }

    @Test fun visiblePortraitsDoNotWaitForAnUnrelatedClubRead() = runBlocking {
        val sessions = BoxSessions(api, Store()) {}
        sessions.signIn(club, false) { api.login(club, qr) }
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val slow = async {
            sessions.authorized(club, {
                started.complete(Unit)
                check(release.await(8, TimeUnit.SECONDS))
            }) {}
        }
        started.await()
        try {
            withTimeout(2_000) {
                val photos = (1..4).map { id ->
                    async {
                        sessions.portrait(club, id.toString()) { request ->
                            check(URI(request.getString("url")).query.contains("personId=$id"))
                            check(request.getJSONObject("headers").getString("X-Fast-DeviceToken") == "device")
                            byteArrayOf(id.toByte())
                        }
                    }
                }
                photos.forEachIndexed { index, photo -> check(photo.await().single().toInt() == index + 1) }
            }
        } finally {
            release.countDown()
            slow.await()
        }
        check(logins == 1)
    }

    @Test fun aPortraitInFlightCannotCrossAnAccountChange() = runBlocking {
        val sessions = BoxSessions(api, Store()) {}
        sessions.signIn(club, false) { api.login(club, qr) }
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val old = async {
            runCatching {
                sessions.portrait(club, "12") {
                    started.complete(Unit)
                    check(release.await(8, TimeUnit.SECONDS))
                    byteArrayOf(1)
                }
            }
        }
        try {
            withTimeout(3_000) {
                started.await()
                sessions.forget(club)
                sessions.signIn(club, false) { api.login(club, qr) }
            }
        } finally { release.countDown() }
        check(old.await().exceptionOrNull() is CancellationException)
        check(sessions.portrait(club, "12") { byteArrayOf(2) }.single().toInt() == 2)
    }

    @Test fun onlyAnUnauthorizedPictureCanTriggerSessionRenewal() = runBlocking {
        val sessions = BoxSessions(api, Store()) {}
        sessions.signIn(club, true) { api.login(club, qr) }
        val denied = runCatching { sessions.portrait(club, "12") { throw Rejected(403) } }
        check((denied.exceptionOrNull() as? Rejected)?.status == 403)
        check(logins == 1 && sessions.canRestore(club))
        val result = sessions.portrait(club, "12") {
            if (logins == 1) throw Rejected(401)
            byteArrayOf(4)
        }
        check(result.single().toInt() == 4 && logins == 2 && sessions.canRestore(club))
    }

    @Test fun portraitsRestoreAStoredSessionAndKeepItsPreviousRouteSnapshotIntact() = runBlocking {
        val store = Store()
        val session = api.login(club, qr)
        session.data.getJSONObject("routes").remove("person.picture")
        store.save(club, session.data)
        val sessions = BoxSessions(api, store) {}
        sessions.authorized(club, api::profile) {}
        val before = checkNotNull(sessions[club]).data
        val photo = sessions.portrait(club, "63000000000000001") { request ->
            val url = URI(request.getString("url"))
            check(url.path == "/api/picture/premium")
            check("personId=63000000000000001" in url.query)
            byteArrayOf(3)
        }
        check(photo.single().toInt() == 3 && logins == 1)
        check(sessions[club]?.has("person.picture") == true)
        check(!before.getJSONObject("routes").has("person.picture"))
    }

    @Test fun confirmedSignInSurvivesUnavailableProfileAndRestart() = runBlocking {
        val store = Store()
        val sessions = BoxSessions(api, store) {}
        sessions.signIn(club, true) { api.login(club, qr) }
        check(runCatching {
            sessions.authorized<Unit, Unit>(club, { throw IOException("offline") }) {}
        }.exceptionOrNull() is IOException)
        val reopened = BoxSessions(api, store) {}
        check(reopened.canRestore(club))
        check(reopened.authorized(club, api::profile) { it.races } == 7)
        check(logins == 1 && reopened[club]?.license != null)
    }

    @Test fun profileRetryIsLimitedToOneGetAndNeverResubmitsCredentials() = runBlocking {
        val sessions = BoxSessions(api, Store()) {}
        sessions.signIn(club, true) { api.login(club, qr) }
        var requests = 0
        val result = sessions.authorized(club, {
            if (++requests == 1) throw java.net.SocketTimeoutException()
            api.profile(it)
        }, retryRead = true) { it.races }
        check(result == 7 && requests == 2 && logins == 1)
        val unavailable = runCatching {
            sessions.authorized<Unit, Unit>(club, { requests++; throw ProviderReadFailure(503) }, retryRead = true) {}
        }
        check(unavailable.exceptionOrNull() is ProviderReadFailure)
        check(requests == 4 && logins == 1 && sessions.canRestore(club))
    }

    @Test fun failedRenewalWriteIsRetriedWithoutAnotherLogin() = runBlocking {
        val store = Store()
        val sessions = BoxSessions(api, store) {}
        sessions.signIn(club, true) { api.login(club, qr) }
        val original = checkNotNull(sessions[club])
        store.failWrites = true
        val result = sessions.authorized(club, {
            if (it === original) throw Rejected(401)
            api.profile(it)
        }) { it.races }
        check(result == 7 && sessions[club] !== original && store.renewals == 1)
        store.failWrites = false
        val renewed = sessions.authorized(club, { it }) { it }
        check(store.renewals == 2 && logins == 2)
        check(store.load(club).getString("tokenGeneration") == renewed.data.getString("tokenGeneration"))
        sessions.forget(club)
        check(!store.exists(club) && sessions[club] == null)
    }

    @Test fun temporarySessionNeverWritesAndRejectionStopsQueuedReadsUntilSignIn() = runBlocking {
        val store = Store()
        val sessions = BoxSessions(api, store) {}
        sessions.signIn(club, false) { api.login(club, qr) }
        val original = sessions[club]
        sessions.authorized(club, {
            if (it === original) throw Rejected(401)
            api.profile(it)
        }) { it }
        check(!store.exists(club) && store.renewals == 0 && logins == 2)
        accepted = false
        val rejected = runCatching { sessions.authorized<Unit, Unit>(club, { throw Rejected(401) }) {} }
        check(rejected.exceptionOrNull() is Rejected && !sessions.canRestore(club))
        check(runCatching { sessions.authorized(club, api::profile) {} }.exceptionOrNull() is CancellationException)
        check(logins == 3 && sessions[club] == null)
        accepted = true
        sessions.signIn(club, false) { api.login(club, qr) }
        check(sessions.canRestore(club) && sessions.authorized(club, api::profile) { it.races } == 7)
    }

    @Test fun logoutInvalidatesActiveAndQueuedClubReads() = verifyLogoutDuringRead(expired = false)

    @Test fun logoutPreventsRenewalForALateUnauthorizedResponse() = verifyLogoutDuringRead(expired = true)

    private fun verifyLogoutDuringRead(expired: Boolean) = runBlocking {
        val store = Store()
        val sessions = BoxSessions(api, store) {}
        sessions.signIn(club, true) { api.login(club, qr) }
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        var consumed = 0
        val slow = async {
            runCatching {
                sessions.authorized(club, {
                    started.complete(Unit)
                    check(release.await(5, TimeUnit.SECONDS))
                    if (expired) throw Rejected(401)
                    api.profile(it)
                }) { consumed++ }
            }
        }
        withTimeout(5000) { started.await() }
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { sessions.authorized(club, api::profile) { consumed++ } }
        }
        sessions.forget(club)
        release.countDown()
        check(slow.await().exceptionOrNull() is CancellationException)
        check(queued.await().exceptionOrNull() is CancellationException)
        check(!store.exists(club) && consumed == 0 && sessions[club] == null && logins == 1)
    }

    @Test fun keepConfirmedRenewalEvenIfTheProfileReadFails() = runBlocking {
        val initial = api.login(club, qr)
        var stored = initial
        val offline = IOException("offline")
        val error = runCatching {
            api.withRenewal<Unit>(initial, onRenewed = { stored = it }) {
                if (it === initial) throw Rejected(401)
                check(stored === it)
                throw offline
            }
        }.exceptionOrNull()
        // Coroutine stack-trace recovery may wrap an IOException with its original cause.
        check((error === offline || error?.cause === offline) && stored !== initial)
        val restored = BoxSession.restore(club, JSONObject(stored.data.toString()))
        check(api.withRenewal(restored, fetch = api::profile).second.races == 7)
        check(logins == 2 && restored.code == initial.code)
        val forbidden = runCatching { api.withRenewal<Unit>(restored) { throw Rejected(403) } }.exceptionOrNull()
        check(forbidden is Rejected && !forbidden.invalidCode)
        accepted = false
        val denied = runCatching { api.withRenewal<Unit>(restored) { throw Rejected(401) } }.exceptionOrNull()
        check(denied is Rejected && denied.invalidCode)
    }

    @Test fun aSupersededAccountCannotRetryUnderTheNewIdentity() = runBlocking {
        val initial = api.login(club, qr)
        var reads = 0
        val error = runCatching {
            api.withRenewal<Unit>(initial, onRenewed = { throw CancellationException() }) {
                reads++
                throw Rejected(401)
            }
        }.exceptionOrNull()
        check(error is CancellationException && reads == 1)
    }

    @Test fun renewOnceOnlyAfterUnauthorized() = runBlocking {
        val session = api.login(club, qr)
        for (failure in listOf(Rejected(403), IOException())) {
            val error = runCatching { api.withRenewal<Unit>(session) { throw failure } }.exceptionOrNull()
            check(error === failure || error?.cause === failure)
        }
        check(logins == 1)
        val (fresh, result) = api.withRenewal(session) {
            if (it === session) throw Rejected(401)
            api.profile(it)
        }
        check(fresh.data.getString("authorizationID") == session.data.getString("authorizationID"))
        check(fresh.data.getString("tokenGeneration") != session.data.getString("tokenGeneration"))
        check(fresh !== session && result.races == 7 && logins == 2)
        check(runCatching { api.withRenewal<Unit>(fresh) { throw Rejected(401) } }.isFailure && logins == 3)
        accepted = false
        check(runCatching { api.withRenewal<Unit>(fresh) { throw Rejected(401) } }.exceptionOrNull() is Rejected)
        check(logins == 4)
    }
}
