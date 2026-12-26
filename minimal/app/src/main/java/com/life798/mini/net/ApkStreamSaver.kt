package com.life798.mini.net

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.min

enum class ApkSaveError {
    EMPTY,
    BAD_HEADER,
    TRUNCATED,
    CANCELLED,
    NETWORK_READ,
    DISK_IO,
}

class ApkStreamException(
    val error: ApkSaveError,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/**
 * 把响应原始字节流写入 `.part`，完整落盘后再原子改名为 `.apk`。
 *
 * 纯 JVM（只用 java.io / java.nio / java.util.zip），不读 Content-Type / Content-Disposition：
 * 即使 Gitee 返回 application/zip，字节流也原样按 `.apk` 保存，绝不解压。
 */
object ApkStreamSaver {

    /** 最多读取末尾 64KB + EOCD 22 字节来找中央目录结束标记。 */
    private const val EOCD_SEARCH_BYTES = 65557

    fun save(
        input: InputStream,
        partFile: File,
        targetFile: File,
        expectedContentLength: Long,
        isCancelled: () -> Boolean = { false },
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): Long {
        require(targetFile.name.endsWith(".apk")) { "目标文件必须是 .apk" }
        require(!targetFile.name.endsWith(".zip")) { "目标文件不能是 zip" }

        try {
            partFile.parentFile?.mkdirs()
        } catch (e: Exception) {
            throw ApkStreamException(ApkSaveError.DISK_IO, "无法创建更新目录", e)
        }

        var renamed = false
        var sawZipHeader = false
        val totalForProgress = if (expectedContentLength > 0L) expectedContentLength else -1L

        try {
            val written = FileOutputStream(partFile).use { fos ->
                var totalWritten = 0L
                val buffer = ByteArray(64 * 1024)
                val prefix = ByteArray(4)
                var prefixCount = 0
                var lastReportedBytes = -1L
                var lastReportTime = 0L

                while (true) {
                    if (isCancelled()) {
                        throw ApkStreamException(ApkSaveError.CANCELLED, "下载已取消")
                    }
                    val read = try {
                        input.read(buffer)
                    } catch (e: Exception) {
                        if (isCancelled()) {
                            throw ApkStreamException(ApkSaveError.CANCELLED, "下载已取消", e)
                        }
                        throw ApkStreamException(ApkSaveError.NETWORK_READ, "读取网络流中断", e)
                    }
                    if (read < 0) break
                    if (read == 0) continue

                    if (prefixCount < 4) {
                        val copy = min(4 - prefixCount, read)
                        System.arraycopy(buffer, 0, prefix, prefixCount, copy)
                        prefixCount += copy
                        if (prefixCount == 4) {
                            if (!hasZipLocalHeader(prefix)) {
                                throw ApkStreamException(
                                    ApkSaveError.BAD_HEADER,
                                    "下载内容不是 APK/ZIP 头",
                                )
                            }
                            sawZipHeader = true
                        }
                    }

                    try {
                        fos.write(buffer, 0, read)
                    } catch (e: Exception) {
                        throw ApkStreamException(ApkSaveError.DISK_IO, "写入 APK 失败", e)
                    }
                    totalWritten += read

                    val now = System.currentTimeMillis()
                    if (totalWritten - lastReportedBytes >= 256 * 1024L || now - lastReportTime >= 300L) {
                        onProgress(totalWritten, totalForProgress)
                        lastReportedBytes = totalWritten
                        lastReportTime = now
                    }
                }

                try {
                    fos.flush()
                    fos.fd.sync()
                } catch (e: Exception) {
                    throw ApkStreamException(ApkSaveError.DISK_IO, "落盘失败", e)
                }
                totalWritten
            }

            onProgress(written, totalForProgress)

            if (written == 0L) {
                throw ApkStreamException(ApkSaveError.EMPTY, "下载内容为空")
            }
            if (!sawZipHeader) {
                throw ApkStreamException(ApkSaveError.BAD_HEADER, "文件小于 ZIP 头长度")
            }
            if (expectedContentLength > 0L && written != expectedContentLength) {
                throw ApkStreamException(
                    ApkSaveError.TRUNCATED,
                    "字节数不完整: $written / $expectedContentLength",
                )
            }
            if (!hasEocdOnDisk(partFile) || !hasApkManifestEntry(partFile)) {
                throw ApkStreamException(ApkSaveError.BAD_HEADER, "ZIP 结构不完整或缺少 AndroidManifest.xml")
            }

            atomicMoveReplace(partFile, targetFile)
            renamed = true
            return written
        } catch (e: ApkStreamException) {
            throw e
        } catch (e: Exception) {
            throw ApkStreamException(ApkSaveError.DISK_IO, "写入文件异常: ${e.javaClass.simpleName}", e)
        } finally {
            if (!renamed) {
                runCatching { if (partFile.exists()) partFile.delete() }
            }
        }
    }

    private fun hasEocdOnDisk(partFile: File): Boolean {
        val len = partFile.length()
        if (len < 22L) return false
        val tailSize = min(len, EOCD_SEARCH_BYTES.toLong()).toInt()
        val tail = ByteArray(tailSize)
        RandomAccessFile(partFile, "r").use { raf ->
            raf.seek(len - tailSize)
            raf.readFully(tail)
        }
        return hasZipEndOfCentralDirectory(tail)
    }

    private fun atomicMoveReplace(source: File, target: File) {
        target.parentFile?.mkdirs()
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
