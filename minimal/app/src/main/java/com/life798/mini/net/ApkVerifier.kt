package com.life798.mini.net

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.life798.mini.core.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.math.min

sealed interface ApkVerifyResult {
    data class Ok(
        val versionCode: Long,
        val versionName: String,
    ) : ApkVerifyResult

    data class Reject(val logReason: String) : ApkVerifyResult
}

/**
 * 安装前 APK 校验（Android PackageManager 运行时封装；纯规则见 [UpdatePackageRules]）。
 *
 * 校验项：
 * 1. 文件存在且后缀为 -release.apk，头为 PK\x03\x04，EOCD 完整，中央目录含 AndroidManifest.xml；
 * 2. getPackageArchiveInfo 可解析，包名必须为 com.life798.mini；
 * 3. versionCode 严格大于当前 BuildConfig.VERSION_CODE，versionName 与目标版本一致（忽略 v）；
 * 4. 签名证书与当前已安装应用一致（API 28+ SigningInfo / 证书轮换 history，API 26–27 signatures；
 *    多签名者要求集合完全一致；拿不到签名信息一律判失败并记日志，绝不跳过）。
 */
object ApkVerifier {

    private const val TAG = "UpdateVerify"
    private const val EOCD_SEARCH_BYTES = 65557

    suspend fun verify(
        context: Context,
        apkFile: File,
        expectedVersion: String,
        currentVersionCode: Long,
    ): ApkVerifyResult = withContext(Dispatchers.IO) {
        verifyBlocking(context, apkFile, expectedVersion, currentVersionCode)
    }

    private fun verifyBlocking(
        context: Context,
        apkFile: File,
        expectedVersion: String,
        currentVersionCode: Long,
    ): ApkVerifyResult {
        return try {
            if (!apkFile.isFile || apkFile.length() <= 0L) {
                return reject("文件不存在或为空")
            }
            if (!apkFile.name.endsWith("-release.apk") || apkFile.name.endsWith(".zip")) {
                return reject("文件名非正式 release APK: ${apkFile.name}")
            }
            if (!checkHeadAndEocd(apkFile) || !hasApkManifestEntry(apkFile)) {
                return reject("ZIP/APK 文件头、EOCD 或 Manifest 条目校验失败")
            }

            val pm = context.packageManager
            val flags = signingFlags()
            val pkgInfo = pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
                ?: return reject("getPackageArchiveInfo 返回 null")

            if (pkgInfo.packageName != EXPECTED_UPDATE_PACKAGE || pkgInfo.packageName != context.packageName) {
                return reject("包名不符: ${pkgInfo.packageName}")
            }

            val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            if (!isHigherVersionCode(archiveCode, currentVersionCode)) {
                return reject("versionCode 非更新: archive=$archiveCode current=$currentVersionCode")
            }
            if (!updateVersionNamesMatch(pkgInfo.versionName, expectedVersion)) {
                return reject("versionName 不符: archive=${pkgInfo.versionName} expected=$expectedVersion")
            }

            val installedPkg = try {
                pm.getPackageInfo(context.packageName, flags)
            } catch (e: Exception) {
                return reject("读取当前已安装包信息失败: ${e.javaClass.simpleName}")
            }

            if (!signaturesMatch(installedPkg, pkgInfo)) {
                return reject("签名证书与当前已安装应用不一致或无法解析签名")
            }

            AppLog.i(TAG, "APK 校验通过 version=${pkgInfo.versionName}($archiveCode)")
            ApkVerifyResult.Ok(archiveCode, pkgInfo.versionName.orEmpty())
        } catch (t: Throwable) {
            AppLog.e(TAG, "校验过程异常", t)
            ApkVerifyResult.Reject("校验异常: ${t.javaClass.simpleName}")
        }
    }

    private fun checkHeadAndEocd(file: File): Boolean {
        val head = ByteArray(4)
        FileInputStream(file).use { fis ->
            var off = 0
            while (off < 4) {
                val n = fis.read(head, off, 4 - off)
                if (n < 0) break
                off += n
            }
            if (off < 4) return false
        }
        if (!hasZipLocalHeader(head)) return false

        val len = file.length()
        if (len < 22L) return false
        val tailSize = min(len, EOCD_SEARCH_BYTES.toLong()).toInt()
        val tail = ByteArray(tailSize)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(len - tailSize)
            raf.readFully(tail)
        }
        return hasZipEndOfCentralDirectory(tail)
    }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
    }

    @Suppress("DEPRECATION")
    private fun signaturesMatch(installed: PackageInfo, archive: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val installedSi = installed.signingInfo ?: return false
            val archiveSi = archive.signingInfo ?: return false
            val installedSigners = installedSi.apkContentsSigners ?: return false
            val archiveSigners = archiveSi.apkContentsSigners ?: return false
            if (installedSigners.isEmpty() || archiveSigners.isEmpty()) return false

            val installedSet = certDigests(installedSigners)
            val archiveCurrentSet = certDigests(archiveSigners)
            if (installedSet.isEmpty() || archiveCurrentSet.isEmpty()) return false

            // 多签名者必须完全一致（与 Android 系统多签名校验规则一致）
            if (installedSi.hasMultipleSigners() || archiveSi.hasMultipleSigners()) {
                return archiveCurrentSet == installedSet
            }

            // 单签名者：当前签名证书直接匹配
            if (archiveCurrentSet.intersect(installedSet).isNotEmpty()) return true

            // 证书轮换：归档 lineage（signingCertificateHistory）里包含当前已安装证书。
            // 系统安装器随后仍会独立验证 proof-of-rotation 签名块，这里不放宽最终安装安全。
            return try {
                val history = archiveSi.signingCertificateHistory
                !history.isNullOrEmpty() && certDigests(history).intersect(installedSet).isNotEmpty()
            } catch (e: Exception) {
                AppLog.w(TAG, "读取归档签名轮换历史失败: ${e.javaClass.simpleName}")
                false
            }
        }

        val installedSigs = installed.signatures
        val archiveSigs = archive.signatures
        if (installedSigs.isNullOrEmpty() || archiveSigs.isNullOrEmpty()) return false
        val installedSet = certDigests(installedSigs)
        val archiveSet = certDigests(archiveSigs)
        return installedSet.isNotEmpty() && installedSet == archiveSet
    }

    private fun certDigests(sigs: Array<Signature>): Set<String> = sigs.map { sig ->
        val md = MessageDigest.getInstance("SHA-256")
        md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
    }.toSet()

    private fun reject(reason: String): ApkVerifyResult.Reject {
        AppLog.w(TAG, "校验拒绝: $reason")
        return ApkVerifyResult.Reject(reason)
    }
}
