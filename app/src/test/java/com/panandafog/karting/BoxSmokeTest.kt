package com.panandafog.karting

import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BoxSmokeTest {
    @Test fun guestSession() {
        assumeTrue(java.lang.Boolean.getBoolean("liveSmoke"))
        val api = ActivityBox(JSONObject(File("../core/.build/checkouts/KartingCore/Resources/ActivityBoxVenues.json").readText()))
        val session = api.start(api.clubs.first())
        check(session.has("login.basicLogin") && session.data.has("deviceToken"))
        check(session.has("person.profileV2") || session.has("person.profile"))
    }
}
