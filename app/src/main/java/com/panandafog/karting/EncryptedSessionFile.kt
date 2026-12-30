package com.panandafog.karting

import android.app.Application
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class EncryptedSessionFile(app: Application, name: String, private val alias: String, private val scope: String) {
    private companion object { val keyLock = Any() }
    private val dir = app.noBackupFilesDir
    private val file = AtomicFile(dir.resolve(name))
    // openRead restores a committed legacy backup, including after an OS upgrade.
    // A .new file on its own is an uncommitted write.
    fun exists() = file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()
    fun remove() = file.delete()

    // Several clubs use one alias. Reading an old session must never create
    // a new key when the existing one is temporarily unavailable.
    private fun key(create: Boolean): SecretKey = synchronized(keyLock) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return@synchronized it }
        if (!create || store.containsAlias(alias)) throw KeyStoreException("Session key unavailable")
        KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
        }.generateKey()
    }

    fun save(data: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD(scope.encodeToByteArray())
        val bytes = cipher.iv + cipher.doFinal(data.toString().encodeToByteArray())
        val target = file
        val out = target.startWrite()
        try {
            out.write(bytes)
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
            throw e
        }
    }

    fun load(): JSONObject {
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD(scope.encodeToByteArray())
        return JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())
    }
}
