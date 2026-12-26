package com.life798.mini.hellobike.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * 订单绑定手机号的不可逆特征：
 * ownerTag = HMAC-SHA256(deviceSecret, "hellobike-owner-v1:" + userGuid + ":" + phone11)
 * deviceSecret 保存在 AndroidKeyStore，不导出；日志绝不输出 ownerTag。
 */
internal fun interface HellobikeOwnerTag {
    fun tag(userGuid: String, phone: String): String
}

internal fun hmacSha256Hex(secret: ByteArray, message: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret, "HmacSHA256"))
    return mac.doFinal(message.toByteArray(Charsets.UTF_8)).toHex()
}

/** 测试/本地可注入的 HMAC 实现；密钥语义与真机一致。 */
internal class HellobikeHmacOwnerTag(secret: ByteArray) : HellobikeOwnerTag {
    private val secret = secret.copyOf()
    override fun tag(userGuid: String, phone: String): String =
        hmacSha256Hex(secret, "hellobike-owner-v1:$userGuid:$phone")
}

/** 真机实现：HMAC-SHA256 密钥只存在于 AndroidKeyStore，deviceSecret 不可导出。 */
internal class HellobikeKeyStoreOwnerTag(context: Context) : HellobikeOwnerTag {
    private val alias = context.applicationContext.packageName + ".hellobike.owner.v1"

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "哈啰本地密钥不可用" }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun mac(key: SecretKey): Mac = try {
        Mac.getInstance("HmacSHA256").apply { init(key) }
    } catch (_: Exception) {
        Mac.getInstance("HmacSHA256", "AndroidKeyStore").apply { init(key) }
    }

    override fun tag(userGuid: String, phone: String): String = synchronized(lock) {
        require(userGuid.isNotBlank()) { "账号标识无效" }
        val message = "hellobike-owner-v1:$userGuid:$phone"
        mac(key(true)).doFinal(message.toByteArray(Charsets.UTF_8)).toHex()
    }

    private companion object {
        val lock = Any()
    }
}

private fun ByteArray.toHex(): String = buildString(size * 2) {
    for (byte in this@toHex) {
        val value = byte.toInt() and 0xff
        append("0123456789abcdef"[value ushr 4])
        append("0123456789abcdef"[value and 0x0f])
    }
}
