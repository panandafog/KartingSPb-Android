package com.panandafog.karting

import android.app.Application
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [28, 35])
class EncryptedSessionFileTest {
    @Test fun interruptedAtomicWriteStillHasARestorableLogin() {
        val app = RuntimeEnvironment.getApplication()
        val dir = app.noBackupFilesDir
        val session = EncryptedSessionFile(app, "fixture", "fixture", "test")
        dir.resolve("fixture.new").writeBytes(byteArrayOf(1))
        check(!session.exists())
        // Android 9 may move the last committed file to .bak until finishWrite.
        dir.resolve("fixture.bak").writeBytes(byteArrayOf(2))
        check(session.exists())
        // The synthetic ciphertext cannot decrypt, but the committed bytes must
        // still be restored by AtomicFile and retained for a later retry.
        check(runCatching { session.load() }.isFailure)
        check(dir.resolve("fixture").readBytes().contentEquals(byteArrayOf(2)))
        check(session.exists())
        session.remove()
        check(!session.exists())
        dir.resolve("fixture").writeBytes(byteArrayOf(3))
        check(session.exists())
    }
}
