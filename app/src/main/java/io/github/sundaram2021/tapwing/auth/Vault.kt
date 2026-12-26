package io.github.sundaram2021.tapwing.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val vaultLock = Any()

/** Synchronize file and key changes across all Vault instances in the app process. */
class Vault(context: Context, testOnly: Boolean = false) {
    private val file = AtomicFile(File(context.noBackupFilesDir, if (testOnly) "test-connection" else "connection"))
    private val alias = if (testOnly) "tapwing.test.v1" else "tapwing.account.v1"
    private val store by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    private fun key(): SecretKey {
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }

    fun read(): JSONObject = synchronized(vaultLock) {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return@synchronized JSONObject() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        JSONObject(String(cipher.doFinal(bytes, 12, bytes.size - 12), Charsets.UTF_8))
    }

    fun registration(): JSONObject = synchronized(vaultLock) {
        val record = read()
        if (!record.has("host")) {
            record.put("host", "urn:uuid:" + UUID.randomUUID())
            write(record)
        }
        record
    }

    fun saveIfCurrent(old: JSONObject, updated: JSONObject) = synchronized(vaultLock) {
        val current = read()
        check(current.optString("host") == old.getString("host") &&
            current.optString("version") == old.optString("version")) { "Connection changed" }
        write(updated.put("version", UUID.randomUUID().toString()))
    }

    private fun write(record: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val encrypted = cipher.iv + cipher.doFinal(record.toString().toByteArray())
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    fun forget() = synchronized(vaultLock) {
        file.delete()
        if (store.containsAlias(alias)) store.deleteEntry(alias)
    }
}
