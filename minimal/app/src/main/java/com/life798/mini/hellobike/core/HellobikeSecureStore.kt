package com.life798.mini.hellobike.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface HellobikeRecords {
    fun read(): JSONObject?
    fun write(value: JSONObject)
}

/** Each record is replaced atomically. Use Dispatchers.IO for all operations. */
internal class HellobikeSecureStore(context: Context, name: String) : HellobikeRecords {
    private val alias = context.packageName + ".hellobike." + name + ".v1"
    // Obtaining noBackupFilesDir can create directories. Defer it to the first I/O call.
    private val file by lazy { AtomicFile(File(context.noBackupFilesDir, "hellobike-$name.bin")) }

    init {
        require(name.matches(Regex("[A-Za-z0-9_-]+")))
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        check(create) { "哈啰本地密钥不可用" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun read(): JSONObject? = synchronized(lock) {
        val bytes = try {
            file.openRead().use { it.readBytes() }
        } catch (missing: FileNotFoundException) {
            val base = file.baseFile
            if (base.exists() || base.parentFile?.canRead() != true || File(base.path + ".bak").exists()) throw missing
            return@synchronized null
        }
        require(bytes.size >= IV_SIZE + 16)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes, 0, IV_SIZE))
        cipher.updateAAD(alias.toByteArray())
        val plaintext = cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
        JSONObject(plaintext.toString(Charsets.UTF_8))
    }

    override fun write(value: JSONObject) = synchronized(lock) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        cipher.updateAAD(alias.toByteArray())
        require(cipher.iv.size == IV_SIZE)
        val encrypted = cipher.iv + cipher.doFinal(value.toString().toByteArray())
        val output = file.startWrite()
        try {
            output.write(encrypted)
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
    }

    fun clear() = synchronized(lock) {
        file.delete()
        check(!file.baseFile.exists()) { "无法清除哈啰本地记录" }
    }

    private companion object {
        const val IV_SIZE = 12
        val lock = Any()
    }
}
