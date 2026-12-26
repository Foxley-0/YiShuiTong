package com.life798.mini.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class UpdatePackageRulesTest {

    private fun buildMinimalZip(entryName: String = "AndroidManifest.xml", comment: String? = null): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            if (comment != null) zos.setComment(comment)
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(byteArrayOf(1, 2, 3, 4, 5))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    @Test
    fun apkFileName_isAlwaysReleaseApk_evenWithZipUrlOrPathTraversal() {
        for (raw in listOf("2.8.0", "v2.8.0", " v2.8.0.zip ", "../../evil.zip", "..\\..\\evil", "a/b/c")) {
            val name = updateApkFileName(raw)
            assertTrue("必须以 -release.apk 结尾: $name", name.endsWith("-release.apk"))
            assertTrue("必须以 .apk 结尾: $name", name.endsWith(".apk"))
            assertFalse("不能是 .zip: $name", name.endsWith(".zip"))
            assertFalse("不能是 .apk.zip: $name", name.endsWith(".apk.zip"))
            assertFalse("不能含路径分隔符: $name", '/' in name || '\\' in name)
            assertFalse("不能含 .. 路径穿越: $name", ".." in name)
        }
        assertEquals("yishuitong-v2.8.0-release.apk", updateApkFileName("v2.8.0"))
    }

    @Test
    fun versionNormalizationAndMatching() {
        assertEquals("2.7.0", normalizeUpdateVersion(" v2.7.0 "))
        assertEquals("2.7.0", normalizeUpdateVersion("V2.7.0"))
        assertEquals("2.7.0", normalizeUpdateVersion("2.7.0"))
        assertTrue(updateVersionNamesMatch("v2.8.0", "2.8.0"))
        assertTrue(updateVersionNamesMatch("2.8.0", "v2.8.0"))
        assertFalse(updateVersionNamesMatch("2.8.1", "2.8.0"))
        assertFalse(updateVersionNamesMatch(null, "2.8.0"))
        assertFalse(updateVersionNamesMatch("  ", "2.8.0"))
    }

    @Test
    fun versionCodeMustBeStrictlyGreater() {
        assertTrue(isHigherVersionCode(41L, 40L))
        assertFalse(isHigherVersionCode(40L, 40L))
        assertFalse(isHigherVersionCode(39L, 40L))
    }

    @Test
    fun httpsOnlyValidation() {
        assertTrue(isAllowedHttpsUrl("https://gitee.com/Foxley/YiShuiTong/releases/download/v2.7.0/x.apk"))
        assertTrue(isAllowedHttpsUrl("https://foruda.gitee.com/attach_file/123/x.apk?token=abc"))
        assertFalse(isAllowedHttpsUrl("http://gitee.com/x.apk"))
        assertFalse(isAllowedHttpsUrl("file:///data/data/x.apk"))
        assertFalse(isAllowedHttpsUrl("https://user:pass@host/x.apk"))
        assertFalse(isAllowedHttpsUrl(""))
        assertFalse(isAllowedHttpsUrl(null))
    }

    @Test
    fun zipHeaderAndEocd_checks() {
        val zip = buildMinimalZip(comment = "note")
        assertTrue(hasZipLocalHeader(zip.copyOf(64)))
        assertFalse(hasZipLocalHeader("<html>404</html>".toByteArray()))
        assertFalse(hasZipLocalHeader("{\"message\":\"Not Found\"}".toByteArray()))
        assertFalse(hasZipLocalHeader(byteArrayOf(0x50, 0x4B, 0x05, 0x06)))
        assertFalse(hasZipLocalHeader(byteArrayOf(0x50, 0x4B)))

        assertTrue(hasZipEndOfCentralDirectory(zip))
        assertTrue(hasZipEndOfCentralDirectory(zip.copyOfRange(5, zip.size)))
        // 截断最后几个字节：EOCD 不完整
        assertFalse(hasZipEndOfCentralDirectory(zip.copyOf(zip.size - 4)))
    }

    @Test
    fun manifestEntry_requiredForApkZip() {
        val dir = java.nio.file.Files.createTempDirectory("update-rules-test").toFile()
        try {
            val withManifest = java.io.File(dir, "a-release.apk")
            withManifest.writeBytes(buildMinimalZip("AndroidManifest.xml"))
            assertTrue(hasApkManifestEntry(withManifest))

            val plainZip = java.io.File(dir, "b-release.apk")
            plainZip.writeBytes(buildMinimalZip("readme.txt"))
            assertFalse(hasApkManifestEntry(plainZip))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun selectReleaseApk_rejectsDebugAndApkZip() {
        assertNull(
            selectReleaseApk(
                listOf(
                    ReleaseAsset("yishuitong-v2.8.0.apk", "https://gitee.com/x/debug.apk"),
                    ReleaseAsset("yishuitong-v2.8.0.apk.zip", "https://gitee.com/x/zipped.apk.zip"),
                    ReleaseAsset("debug-release.apk", ""), // URL 为空也不可下载
                )
            )
        )
        assertEquals(
            "https://gitee.com/x/yishuitong-v2.8.0-release.apk",
            selectReleaseApk(
                listOf(
                    ReleaseAsset("yishuitong-v2.8.0.apk", "https://gitee.com/x/debug.apk"),
                    ReleaseAsset(
                        "yishuitong-v2.8.0-release.apk",
                        "https://gitee.com/x/yishuitong-v2.8.0-release.apk",
                    ),
                )
            ),
        )
    }
}
