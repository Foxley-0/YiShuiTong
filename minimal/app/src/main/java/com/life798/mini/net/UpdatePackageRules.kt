package com.life798.mini.net

import java.net.URI
import java.util.zip.ZipFile

/**
 * 更新包保存、命名与字节校验的纯规则。
 *
 * 不引用任何 android.* / AppLog 类，JVM 单测可直接运行。
 * 不信任 Content-Type / URL 后缀 / Content-Disposition：文件名固定由这里生成 `.apk`。
 */
const val EXPECTED_UPDATE_PACKAGE = "com.life798.mini"

/** 去掉前导 v（忽略大小写）并去空白，例如 " v2.7.0 " -> "2.7.0"。 */
fun normalizeUpdateVersion(version: String): String {
    val trimmed = version.trim()
    return if (trimmed.startsWith("v", ignoreCase = true)) trimmed.substring(1) else trimmed
}

fun updateVersionNamesMatch(archiveVersionName: String?, expectedVersion: String): Boolean {
    if (archiveVersionName.isNullOrBlank()) return false
    return normalizeUpdateVersion(archiveVersionName) == normalizeUpdateVersion(expectedVersion)
}

/** 归档 versionCode 必须严格大于当前安装版本。 */
fun isHigherVersionCode(archiveVersionCode: Long, currentVersionCode: Long): Boolean {
    return archiveVersionCode > currentVersionCode
}

/**
 * 固定生成私有目录内的正式 APK 文件名。
 *
 * - 永远以 `-release.apk` 结尾，绝不产生 `.zip` / `.apk.zip`；
 * - 过滤路径分隔符、连续点等，彻底防路径穿越；
 * - 版本号里的非法字符只保留字母数字与 `-`、`_`、`.`。
 */
fun updateApkFileName(version: String): String {
    val safe = normalizeUpdateVersion(version)
        .filter { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
        .replace(Regex("\\.{2,}"), ".")
        .trim('.', '-', '_')
        .take(64)
        .ifBlank { "unknown" }
    return "yishuitong-v$safe-release.apk"
}

/** 仅接受 https（且主机非空、不带内嵌账号密码）。 */
fun isAllowedHttpsUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    return try {
        val uri = URI(url.trim())
        uri.scheme.equals("https", ignoreCase = true) &&
            !uri.host.isNullOrBlank() &&
            uri.userInfo.isNullOrEmpty()
    } catch (_: Exception) {
        false
    }
}

/** APK 属于 ZIP 容器，首 4 字节必须是本地文件头 PK\x03\x04。 */
fun hasZipLocalHeader(firstBytes: ByteArray): Boolean {
    return firstBytes.size >= 4 &&
        firstBytes[0] == 0x50.toByte() &&
        firstBytes[1] == 0x4B.toByte() &&
        firstBytes[2] == 0x03.toByte() &&
        firstBytes[3] == 0x04.toByte()
}

/**
 * 校验末尾切片里包含完整 End of Central Directory（PK\x05\x06），且注释长度正好到末尾。
 * 用来识别被截断或只下了一半的文件（尤其服务端没给 Content-Length 时）。
 */
fun hasZipEndOfCentralDirectory(tailBytes: ByteArray): Boolean {
    if (tailBytes.size < 22) return false
    for (i in tailBytes.size - 22 downTo 0) {
        if (tailBytes[i] == 0x50.toByte() &&
            tailBytes[i + 1] == 0x4B.toByte() &&
            tailBytes[i + 2] == 0x05.toByte() &&
            tailBytes[i + 3] == 0x06.toByte()
        ) {
            val commentLen = (tailBytes[i + 20].toInt() and 0xFF) or
                ((tailBytes[i + 21].toInt() and 0xFF) shl 8)
            if (i + 22 + commentLen == tailBytes.size) return true
        }
    }
    return false
}

/**
 * 通过 ZIP 中央目录确认是 APK（含 AndroidManifest.xml），而不是改名的 HTML/普通压缩包。
 * 使用纯 JDK `java.util.zip.ZipFile`，不解压任何条目内容。
 */
fun hasApkManifestEntry(apkFile: java.io.File): Boolean {
    if (!apkFile.isFile || apkFile.length() <= 0L) return false
    return try {
        ZipFile(apkFile).use { zip ->
            zip.getEntry("AndroidManifest.xml") != null
        }
    } catch (_: Exception) {
        false
    }
}
