package com.panandafog.karting

import java.io.IOException
import org.junit.Test

class ProviderRequestsTest {
    @Test fun driveSeparatesClubAndProfileResults() {
        val plan = Club.DRIVE.requests
        check(!plan.usesBox && !plan.directLive)
        check(plan.archive(0).kartChrono)
        check(plan.archive(12).url.endsWith("/archive/?runId=12"))
        val public = plan.archive(12, publicCatalog = true)
        check(!public.kartChrono && public.url.endsWith("/tracks/drive/heats/12"))
        check(runCatching { plan.archive(0, 100) }.exceptionOrNull() is IOException)
    }

    @Test fun requestsAreScopedAndValidated() {
        for (club in Club.entries.filter { it != Club.DRIVE && it != Club.PRIMO }) {
            val plan = club.requests
            check(plan.usesBox && plan.directLive && plan.publicFallback)
            check(plan.timeoutMillis == 10_000L)
            check(plan.subscription == "listen track:${club.key}")
            check(plan.socket().url.encodedPath == "/ws")
            check(plan.archive(0, 200).url.endsWith("/${club.key}/heats?start_time=200"))
            check(plan.profile(8).endsWith("/${club.key}/drivers/8"))
            check(plan.ranking(true, 7).endsWith("/${club.key}/karts?m=times&p=7d"))
            check(runCatching { plan.ranking(false, 9) }.exceptionOrNull() is IOException)
            check(runCatching { plan.profile(0) }.exceptionOrNull() is IOException)
        }
    }

    @Test fun retryAndAlternateFormatsAreIndependentOfRenewal() {
        val plan = Club.PREMIUM.requests
        check(plan.failure(401, authenticated = true).renew)
        check(!plan.failure(401).renew)
        check(plan.failure(503).retryMillis == 1000L)
        check(plan.failure(null, malformed = true).alternate)
        check(plan.failure(406).alternate)
        for (status in listOf(403, 429)) {
            check(plan.failure(status, authenticated = true) == ReadDecision(false, null, false))
        }
    }
}
