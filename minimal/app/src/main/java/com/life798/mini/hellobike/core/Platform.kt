package com.life798.mini.hellobike.core

import android.graphics.BitmapFactory
import android.os.SystemClock
import java.security.MessageDigest
import java.util.UUID

internal fun currentTimeMillis() = System.currentTimeMillis()
internal fun monotonicMillis() = SystemClock.elapsedRealtime()
internal fun randomUuid() = UUID.randomUUID().toString()
internal fun md5Hex(value: String): String =
    MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal fun platformImageDimensions(bytes: ByteArray): Pair<Int, Int>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    return bounds.outWidth to bounds.outHeight
}
