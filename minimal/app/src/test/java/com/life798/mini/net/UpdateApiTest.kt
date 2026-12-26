package com.life798.mini.net

import com.life798.mini.core.ApiResult
import com.life798.mini.core.UpdateChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 更新源 URL 映射、release JSON 解析、APK 资产选择单测。 */
class UpdateApiTest {

    @Test
    fun channelUrlMapping() {
        assertEquals(
            "https://gitee.com/api/v5/repos/Foxley/YiShuiTong/releases/latest",
            UpdateEndpoints.apiUrl(UpdateChannel.GITEE),
        )
        assertEquals(
            "https://api.github.com/repos/Foxley-0/YiShuiTong/releases/latest",
            UpdateEndpoints.apiUrl(UpdateChannel.GITHUB),
        )
        assertEquals(
            "https://gitee.com/Foxley/YiShuiTong/releases/tag/v2.6.1",
            UpdateEndpoints.releasePageUrl(UpdateChannel.GITEE, "v2.6.1"),
        )
        assertEquals(
            "https://github.com/Foxley-0/YiShuiTong/releases/tag/v2.6.1",
            UpdateEndpoints.releasePageUrl(UpdateChannel.GITHUB, "v2.6.1"),
        )
    }

    @Test
    fun giteeJson_parse_andSelectsReleaseApkOnly() {
        val json = """
            {
              "tag_name": "v2.6.1",
              "name": "一水通 v2.6.1",
              "created_at": "2026-12-20T10:00:00+08:00",
              "body": "## 更新\n- 修复问题",
              "assets": [
                {"name": "yishuitong-v2.6.1.apk", "browser_download_url": "https://gitee.com/x/debug.apk"},
                {"name": "yishuitong-v2.6.1-release.apk", "browser_download_url": "https://gitee.com/x/release.apk"}
              ]
            }
        """.trimIndent()
        val r = parseReleaseJson(UpdateChannel.GITEE, json)
        assertTrue(r is ApiResult.Ok)
        val info = (r as ApiResult.Ok).data
        assertEquals("2.6.1", info.version)
        assertEquals("一水通 v2.6.1", info.title)
        assertEquals("https://gitee.com/x/release.apk", info.apkUrl)
        assertEquals("https://gitee.com/Foxley/YiShuiTong/releases/tag/v2.6.1", info.pageUrl)
        assertEquals("2026-12-20", info.publishedAt)
        assertEquals(UpdateChannel.GITEE, info.channel)
        assertEquals("## 更新\n- 修复问题", info.body)
    }

    @Test
    fun giteeJson_noAssets_noDebugFallback() {
        val json = """
            {
              "tag_name": "v2.7.0",
              "name": "",
              "created_at": "2026-12-21T00:00:00Z",
              "assets": [
                {"name": "yishuitong-v2.7.0.apk", "browser_download_url": "https://gitee.com/x/debug.apk"}
              ]
            }
        """.trimIndent()
        val r = parseReleaseJson(UpdateChannel.GITEE, json) as ApiResult.Ok
        assertNull(r.data.apkUrl)
        assertEquals("v2.7.0", r.data.title)
    }

    @Test
    fun githubJson_parse_withHtmlUrlAndAssets() {
        val json = """
            {
              "tag_name": "v2.6.0",
              "name": "一水通 v2.6.0",
              "published_at": "2026-12-18T12:00:00Z",
              "html_url": "https://github.com/Foxley-0/YiShuiTong/releases/tag/v2.6.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {"name": "yishuitong-v2.6.0.apk", "browser_download_url": "https://github.com/x/debug.apk"},
                {"name": "yishuitong-v2.6.0-release.apk", "browser_download_url": "https://github.com/x/release.apk"}
              ]
            }
        """.trimIndent()
        val info = (parseReleaseJson(UpdateChannel.GITHUB, json) as ApiResult.Ok).data
        assertEquals("2.6.0", info.version)
        assertEquals("https://github.com/x/release.apk", info.apkUrl)
        assertEquals("2026-12-18", info.publishedAt)
        assertEquals("https://github.com/Foxley-0/YiShuiTong/releases/tag/v2.6.0", info.pageUrl)
        assertEquals(UpdateChannel.GITHUB, info.channel)
    }

    @Test
    fun githubJson_missingHtmlUrl_usesChannelMapping() {
        val json = """{"tag_name":"v2.8.0","published_at":"2026-12-22T00:00:00Z"}"""
        val info = (parseReleaseJson(UpdateChannel.GITHUB, json) as ApiResult.Ok).data
        assertEquals(
            "https://github.com/Foxley-0/YiShuiTong/releases/tag/v2.8.0",
            info.pageUrl,
        )
        assertNull(info.apkUrl)
    }

    @Test
    fun githubPrerelease_rejected() {
        val json = """{"tag_name":"v3.0.0","prerelease":true}"""
        assertTrue(parseReleaseJson(UpdateChannel.GITHUB, json) is ApiResult.Err)
    }

    @Test
    fun missingTag_rejected() {
        assertTrue(parseReleaseJson(UpdateChannel.GITEE, """{"name":"x"}""") is ApiResult.Err)
        assertTrue(parseReleaseJson(UpdateChannel.GITEE, "not json") is ApiResult.Err)
    }

    @Test
    fun selectReleaseApk_ignoresDebugAndNonApk() {
        assertNull(
            selectReleaseApk(
                listOf(
                    ReleaseAsset("yishuitong-v2.6.0.apk", "https://x/debug.apk"),
                    ReleaseAsset("WaterWidget-v2.6.0.apk", "https://x/w-debug.apk"),
                    ReleaseAsset("notes-release.txt", "https://x/notes.txt"),
                )
            )
        )
        assertEquals(
            "https://x/release.apk",
            selectReleaseApk(
                listOf(
                    ReleaseAsset("yishuitong-v2.6.0.apk", "https://x/debug.apk"),
                    ReleaseAsset("yishuitong-v2.6.0-release.apk", "https://x/release.apk"),
                )
            ),
        )
    }

    @Test
    fun downloadTarget_giteeDirect_neverUsesMirror() = runBlocking {
        var mirrored = false
        val target = UpdateEndpoints.downloadTarget(
            channel = UpdateChannel.GITEE,
            apkUrl = "https://gitee.com/x/yishuitong-v2.6.1-release.apk",
            githubResolve = { mirrored = true; "https://mirror/x" },
        )
        assertEquals("https://gitee.com/x/yishuitong-v2.6.1-release.apk", target)
        assertTrue(!mirrored)
    }

    @Test
    fun downloadTarget_githubUsesMirror_neverFallsBackToPageOrCrossChannel() = runBlocking {
        val mirrored = UpdateEndpoints.downloadTarget(
            channel = UpdateChannel.GITHUB,
            apkUrl = "https://github.com/Foxley-0/YiShuiTong/releases/download/v2.6.1/yishuitong-v2.6.1-release.apk",
            githubResolve = { "https://mirror.example/$it" },
        )
        assertEquals(
            "https://mirror.example/https://github.com/Foxley-0/YiShuiTong/releases/download/v2.6.1/yishuitong-v2.6.1-release.apk",
            mirrored,
        )

        // 镜像全失败：返回 null，绝不退回 release pageUrl，也不跨渠道改用 Gitee
        val mirrorFailed = UpdateEndpoints.downloadTarget(
            channel = UpdateChannel.GITHUB,
            apkUrl = "https://github.com/Foxley-0/YiShuiTong/releases/download/v2.6.1/yishuitong-v2.6.1-release.apk",
            githubResolve = { null },
        )
        assertNull(mirrorFailed)

        val noApk = UpdateEndpoints.downloadTarget(
            channel = UpdateChannel.GITHUB,
            apkUrl = null,
            githubResolve = { error("无正式 APK 时不应探测镜像") },
        )
        assertNull(noApk)
    }

    @Test
    fun downloadTarget_giteeNoApk_returnsNull_neverUsesPageOrMirror() = runBlocking {
        var called = false
        val target = UpdateEndpoints.downloadTarget(
            channel = UpdateChannel.GITEE,
            apkUrl = null,
            githubResolve = { called = true; "https://mirror/$it" },
        )
        assertNull(target)
        assertTrue(!called)
    }

    @Test
    fun downloadTarget_rejectsNonHttpsOrBlankMirrorResult() = runBlocking {
        assertNull(
            UpdateEndpoints.downloadTarget(
                channel = UpdateChannel.GITEE,
                apkUrl = "http://gitee.com/Foxley/YiShuiTong/releases/download/v2.6.1/yishuitong-v2.6.1-release.apk",
                githubResolve = { error("不应探测镜像") },
            )
        )
        assertNull(
            UpdateEndpoints.downloadTarget(
                channel = UpdateChannel.GITHUB,
                apkUrl = "https://github.com/Foxley-0/YiShuiTong/releases/download/v2.6.1/yishuitong-v2.6.1-release.apk",
                githubResolve = { "http://insecure-mirror/x.apk" },
            )
        )
    }
}
