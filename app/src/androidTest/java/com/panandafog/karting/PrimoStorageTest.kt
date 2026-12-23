package com.panandafog.karting

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PrimoStorageTest {
    @Test fun encryptedAccountRoundTripAndClubIsolation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application
        fun file(scope: String) = EncryptedSessionFile(app, "primo-fixture", "karting.fixture", scope)
        val store = file("primo")
        try {
            val value = JSONObject().put("marker", "private-fixture").put("memberID", "11")
            store.save(value)
            check(store.exists())
            check(!app.noBackupFilesDir.resolve("primo-fixture").readBytes().decodeToString().contains("private-fixture"))
            check(file("primo").load().getString("memberID") == "11")
            check(runCatching { file("other").load() }.isFailure)
            val config = cabinet("ranking", JSONObject().put("html", "var results_config = {\nmember_log_id: 11,\ncount: 20\n};"))
            check(config.getString("memberID") == "11")
        } finally {
            store.remove()
        }
        check(!store.exists())
    }
}
