package com.life798.mini.net

import com.life798.mini.BuildConfig
import com.life798.mini.core.ApiResult
import com.life798.mini.core.AppLog
import com.life798.mini.core.UpdateChannel
import com.life798.mini.core.UpdateInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * 更新渠道的固定地址映射。
 *
 * 全部集中在这里，避免检查、页面跳转、下载三条链路各拼一份 URL 走偏。
 */
object UpdateEndpoints {

    const val GITEE_REPO = "Foxley/YiShuiTong"
    const val GITHUB_REPO = "Foxley-0/YiShuiTong"

    const val GITEE_API_URL =
        "https://gitee.com/api/v5/repos/$GITEE_REPO/releases/latest"
    const val GITHUB_API_URL =
        "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

    fun apiUrl(channel: UpdateChannel): String = when (channel) {
        UpdateChannel.GITEE -> GITEE_API_URL
        UpdateChannel.GITHUB -> GITHUB_API_URL
    }

    fun releasePageUrl(channel: UpdateChannel, tag: String): String = when (channel) {
        UpdateChannel.GITEE -> "https://gitee.com/$GITEE_REPO/releases/tag/$tag"
        UpdateChannel.GITHUB -> "https://github.com/$GITHUB_REPO/releases/tag/$tag"
    }

    /**
     * 应用内下载的正式 APK 地址（严格渠道隔离，永不退回 release pageUrl）。
     *
     * - Gitee：只用当前更新信息里的 `info.apkUrl` 原链，不探测镜像；
     * - GitHub：在原链上跑当前渠道内的 GithubMirror 探测（原链优先），镜像全失败返回 null；
     * - apkUrl 为空或解析结果非 HTTPS 返回 null，由界面提示失败并允许在当前渠道重试。
     */
    suspend fun downloadTarget(
        channel: UpdateChannel,
        apkUrl: String?,
        githubResolve: suspend (String) -> String?,
    ): String? {
        val apk = apkUrl?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (!isAllowedHttpsUrl(apk)) return null
        val resolved = when (channel) {
            UpdateChannel.GITEE -> apk
            UpdateChannel.GITHUB -> githubResolve(apk)?.trim()?.takeIf { it.isNotBlank() }
        } ?: return null
        return resolved.takeIf { isAllowedHttpsUrl(it) }
    }
}

/** Release 资产。 */
data class ReleaseAsset(val name: String, val downloadUrl: String = "")

/**
 * 只认 `-release.apk` 结尾的正式包。
 *
 * CI 同时上传 debug 包（`yishuitong-v2.6.0.apk`）和正式包
 * （`yishuitong-v2.6.0-release.apk`），绝不能把 debug 包当更新推给用户。
 */
internal fun selectReleaseApk(assets: List<ReleaseAsset>): String? = assets
    .firstOrNull { it.name.endsWith("-release.apk") && it.downloadUrl.isNotBlank() }
    ?.downloadUrl

/**
 * 解析 Gitee / GitHub 的 release JSON。
 *
 * 纯函数、不依赖 Android 的 `org.json`，JVM 单测可以直接喂 JSON 文本验证。
 */
internal fun parseReleaseJson(channel: UpdateChannel, text: String): ApiResult<UpdateInfo> {
    val root = try {
        MiniJson.parse(text) as? Map<*, *>
    } catch (e: Exception) {
        null
    } ?: return ApiResult.Err("响应解析失败")

    if (root["draft"] == true || root["prerelease"] == true) {
        return ApiResult.Err("最新 release 是预发布版本")
    }

    val tag = (root["tag_name"] as? String).orEmpty()
    if (tag.isBlank()) return ApiResult.Err("响应缺少 tag_name")

    val assets = (root["assets"] as? List<*>).orEmpty().mapNotNull { item ->
        val obj = item as? Map<*, *> ?: return@mapNotNull null
        val name = (obj["name"] as? String).orEmpty()
        val url = (obj["browser_download_url"] as? String).orEmpty()
        ReleaseAsset(name, url)
    }
    val apkUrl = selectReleaseApk(assets)

    val pageUrl = when (channel) {
        UpdateChannel.GITEE -> UpdateEndpoints.releasePageUrl(channel, tag)
        UpdateChannel.GITHUB -> (root["html_url"] as? String)
            ?.takeIf { it.isNotBlank() }
            ?: UpdateEndpoints.releasePageUrl(channel, tag)
    }
    val dateRaw = when (channel) {
        UpdateChannel.GITEE -> root["created_at"] as? String
        UpdateChannel.GITHUB -> root["published_at"] as? String
    }
    val title = (root["name"] as? String)?.takeIf { it.isNotBlank() } ?: tag

    return ApiResult.Ok(
        UpdateInfo(
            version = tag.removePrefix("v"),
            title = title,
            pageUrl = pageUrl,
            apkUrl = apkUrl,
            publishedAt = dateRaw.orEmpty().take(10),
            body = (root["body"] as? String).orEmpty(),
            channel = channel,
        )
    )
}

/**
 * 查更新源最新 release。
 *
 * Gitee 与 GitHub 各自独立请求，不跨渠道复用结果；OkHttp Call 与协程取消绑定，
 * 切换渠道时旧请求会被真正取消。
 */
class UpdateApi {

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }

    suspend fun latest(channel: UpdateChannel): ApiResult<UpdateInfo> =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(UpdateEndpoints.apiUrl(channel))
                .header("Accept", "application/json")
                // Gitee / GitHub 都不带 token；User-Agent 必填
                .header("User-Agent", "798-mini/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            when (val r = execute(request, channel)) {
                is ApiResult.Ok -> parseReleaseJson(channel, r.data)
                is ApiResult.Err -> r
            }
        }

    private suspend fun execute(
        request: Request,
        channel: UpdateChannel,
    ): ApiResult<String> = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!cont.isActive) return
                val name = channel.displayName
                AppLog.w("Update", "连接 $name 失败: ${e.javaClass.simpleName} ${e.message}")
                cont.resume(ApiResult.Err("无法连接 $name，请检查网络"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { resp ->
                    if (!cont.isActive) return
                    val code = resp.code
                    if (code == 404) {
                        cont.resume(ApiResult.Err("仓库还没有发布过 release"))
                        return
                    }
                    if (!resp.isSuccessful) {
                        cont.resume(ApiResult.Err("${channel.displayName} 返回 HTTP $code"))
                        return
                    }
                    val text = resp.body?.string()
                    if (text.isNullOrBlank()) {
                        cont.resume(ApiResult.Err("响应为空"))
                    } else {
                        cont.resume(ApiResult.Ok(text))
                    }
                }
            }
        })
    }
}

internal val UpdateChannel.displayName: String
    get() = when (this) {
        UpdateChannel.GITEE -> "Gitee"
        UpdateChannel.GITHUB -> "GitHub"
    }

/**
 * 极简 JSON 解析器（对象 / 数组 / 字符串 / 数字 / 布尔 / null）。
 *
 * 只服务于更新接口：不引第三方库，也不依赖 Android 的 `org.json`（JVM 单测里是桩实现）。
 */
internal object MiniJson {

    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.readValue()
        parser.skipWhitespace()
        if (!parser.atEnd()) error("JSON 末尾有多余内容")
        return value
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun atEnd(): Boolean = i >= s.length

        fun skipWhitespace() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (i >= s.length) error("JSON 意外结束")
            return when (val c = s[i]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> if (c == '-' || c.isDigit()) readNumber() else error("非法 JSON 字符: $c")
            }
        }

        private fun expect(word: String) {
            if (!s.startsWith(word, i)) error("期望 $word")
            i += word.length
        }

        private fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            skipWhitespace()
            if (i < s.length && s[i] == '}') {
                i++
                return map
            }
            while (true) {
                skipWhitespace()
                if (i >= s.length || s[i] != '"') error("对象的键必须是字符串")
                val key = readString()
                skipWhitespace()
                if (i >= s.length || s[i] != ':') error("缺少冒号")
                i++
                map[key] = readValue()
                skipWhitespace()
                if (i >= s.length) error("对象未闭合")
                when (s[i]) {
                    ',' -> i++
                    '}' -> { i++; return map }
                    else -> error("对象中出现非法字符: ${s[i]}")
                }
            }
        }

        private fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            i++ // [
            skipWhitespace()
            if (i < s.length && s[i] == ']') {
                i++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                if (i >= s.length) error("数组未闭合")
                when (s[i]) {
                    ',' -> i++
                    ']' -> { i++; return list }
                    else -> error("数组中出现非法字符: ${s[i]}")
                }
            }
        }

        private fun readString(): String {
            i++ // opening quote
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) error("转义不完整")
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) error("Unicode 转义不完整")
                                val hex = s.substring(i, i + 4)
                                i += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> error("未知转义: $e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("字符串未闭合")
        }

        private fun readNumber(): Any {
            val start = i
            if (s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            val raw = s.substring(start, i)
            return raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: error("非法数字: $raw")
        }
    }
}
