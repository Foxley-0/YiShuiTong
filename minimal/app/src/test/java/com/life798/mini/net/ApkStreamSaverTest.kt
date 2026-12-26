package com.life798.mini.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkStreamSaverTest {

    private fun buildFakeApkBytes(): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(ByteArray(2048) { (it % 127).toByte() })
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("classes.dex"))
            zos.write(ByteArray(8192) { (it % 251).toByte() })
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = java.nio.file.Files.createTempDirectory("apk-saver-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun savesAsApkEvenWhenServerRepresentsZip() = withTempDir { dir ->
        // Gitee 场景：Content-Type 是 application/zip，甚至 URL 看起来像 zip；保存逻辑不看 MIME/后缀，
        // 只把原始字节流写入固定 .apk 文件名。
        val bytes = buildFakeApkBytes()
        val target = File(dir, updateApkFileName("v2.8.0"))
        val part = File(dir, target.name + ".part")
        val progress = mutableListOf<Pair<Long, Long>>()

        val written = ApkStreamSaver.save(
            input = ByteArrayInputStream(bytes),
            partFile = part,
            targetFile = target,
            expectedContentLength = bytes.size.toLong(),
            onProgress = { d, t -> progress.add(d to t) },
        )

        assertEquals(bytes.size.toLong(), written)
        assertTrue(target.exists())
        assertTrue(target.name.endsWith("-release.apk"))
        assertFalse(target.name.endsWith(".zip"))
        assertFalse("成功后 .part 必须消失", part.exists())
        assertArrayEquals(bytes, target.readBytes())
        assertTrue("必须回调进度", progress.isNotEmpty())
        assertEquals(bytes.size.toLong() to bytes.size.toLong(), progress.last())
        assertTrue(hasApkManifestEntry(target))
    }

    @Test
    fun rejectsHtmlAndJsonErrorPages_andCleansPart() = withTempDir { dir ->
        for (body in listOf("<html><body>404</body></html>", "{\"message\":\"Not Found\"}", "PK")) {
            val target = File(dir, updateApkFileName("2.8.0"))
            val part = File(dir, target.name + ".part")
            try {
                ApkStreamSaver.save(
                    input = ByteArrayInputStream(body.toByteArray()),
                    partFile = part,
                    targetFile = target,
                    expectedContentLength = body.toByteArray().size.toLong(),
                )
                fail("非 APK 内容应抛异常: $body")
            } catch (e: ApkStreamException) {
                assertTrue(e.error in listOf(ApkSaveError.BAD_HEADER, ApkSaveError.EMPTY))
            }
            assertFalse(part.exists())
            assertFalse(target.exists())
        }
    }

    @Test
    fun rejectsTruncatedContentLength_andDoesNotOverwriteExistingApk() = withTempDir { dir ->
        val full = buildFakeApkBytes()
        val target = File(dir, updateApkFileName("2.8.0"))
        val oldBytes = full.copyOf(full.size / 2).also { target.writeBytes(full) }
        val part = File(dir, target.name + ".part")

        try {
            ApkStreamSaver.save(
                input = ByteArrayInputStream(oldBytes),
                partFile = part,
                targetFile = target,
                expectedContentLength = full.size.toLong(),
            )
            fail("截断字节流应抛异常")
        } catch (e: ApkStreamException) {
            assertEquals(ApkSaveError.TRUNCATED, e.error)
        }
        assertFalse(part.exists())
        // 旧的有效 APK 在新下载失败时未被破坏（系统安装器可能还在异步读取）
        assertArrayEquals(full, target.readBytes())
    }

    @Test
    fun rejectsTruncatedZipWithoutReliableContentLength() = withTempDir { dir ->
        val full = buildFakeApkBytes()
        val cut = full.copyOf(full.size - 30) // 砍掉 EOCD 尾部
        val target = File(dir, updateApkFileName("2.8.0"))
        val part = File(dir, target.name + ".part")

        try {
            ApkStreamSaver.save(
                input = ByteArrayInputStream(cut),
                partFile = part,
                targetFile = target,
                expectedContentLength = -1L, // Content-Length 未知时靠 EOCD + Manifest 兜底
            )
            fail("缺少完整 EOCD 应判失败")
        } catch (e: ApkStreamException) {
            assertEquals(ApkSaveError.BAD_HEADER, e.error)
        }
        assertFalse(part.exists())
        assertFalse(target.exists())
    }

    @Test
    fun rejectsNonApkZip_andEmptyFile() = withTempDir { dir ->
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("not-manifest.txt"))
            zos.write(1)
            zos.closeEntry()
        }
        val target = File(dir, updateApkFileName("2.8.0"))
        val part = File(dir, target.name + ".part")

        try {
            ApkStreamSaver.save(ByteArrayInputStream(baos.toByteArray()), part, target, baos.size().toLong())
            fail("普通 zip 不含 AndroidManifest.xml 应拒绝")
        } catch (e: ApkStreamException) {
            assertEquals(ApkSaveError.BAD_HEADER, e.error)
        }
        assertFalse(part.exists())

        try {
            ApkStreamSaver.save(ByteArrayInputStream(ByteArray(0)), part, target, 0L)
            fail("空文件应拒绝")
        } catch (e: ApkStreamException) {
            assertEquals(ApkSaveError.EMPTY, e.error)
        }
        assertFalse(part.exists())
    }

    @Test
    fun cancellation_stopsWritingAndDeletesPart() = withTempDir { dir ->
        val bytes = buildFakeApkBytes()
        val target = File(dir, updateApkFileName("2.8.0"))
        val part = File(dir, target.name + ".part")
        var cancelled = false

        try {
            ApkStreamSaver.save(
                input = ByteArrayInputStream(bytes),
                partFile = part,
                targetFile = target,
                expectedContentLength = bytes.size.toLong(),
                isCancelled = { cancelled },
                onProgress = { _, _ -> cancelled = true }, // 首次进度回调后立即取消
            )
            fail("取消应抛 CANCELLED")
        } catch (e: ApkStreamException) {
            assertEquals(ApkSaveError.CANCELLED, e.error)
        }
        assertFalse(part.exists())
        assertFalse(target.exists())
    }

    @Test
    fun cleanStalePartFiles_keepsCompletedApk() = withTempDir { dir ->
        val completed = File(dir, "yishuitong-v2.8.0-release.apk").apply { writeBytes(byteArrayOf(1, 2)) }
        val stale1 = File(dir, "yishuitong-v2.8.0-release.apk.part").apply { writeBytes(byteArrayOf(3)) }
        val stale2 = File(dir, "old-release.apk.part").apply { writeBytes(byteArrayOf(4)) }
        ApkDownloader.cleanStalePartFiles(dir)
        assertTrue(completed.exists())
        assertFalse(stale1.exists())
        assertFalse(stale2.exists())
    }
}
