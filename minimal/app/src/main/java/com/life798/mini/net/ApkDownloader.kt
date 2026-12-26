package com.life798.mini.net

import com.life798.mini.BuildConfig
import com.life798.mini.core.AppLog
import com.life798.mini.core.UpdateMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 应用内 APK 下载器。
 *
 * - 使用独立 OkHttpClient（不复用 UpdateApi 的 12s callTimeout）；
 * - 不限制整体 callTimeout，只用 connect/read/write 超时防止卡死，大文件可下完；
 * - 网络拦截器逐个网络跳检查 https，确保 302 跳转（包括中间每一跳与最终地址）都不落回 http；
 * - 完全不关心 Content-Type：Gitee 返回 application/zip 也原样落盘为 .apk；
 * - 协程取消时立即 call.cancel()，停止读流与写文件，并删除 .part。
 */
class ApkDownloader {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // 0 = 不设整体超时，只靠连接/读写超时
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(false)
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                if (!req.url.scheme.equals("https", ignoreCase = true)) {
                    throw IOException("拒绝非 HTTPS 跳转: ${req.url.scheme}")
                }
                chain.proceed(req)
            }
            .build()
    }

    suspend fun download(
        url: String,
        targetFile: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Long = withContext(Dispatchers.IO) {
        require(targetFile.name.endsWith("-release.apk")) { "只接受正式 release APK 文件名" }
        if (!isAllowedHttpsUrl(url)) {
            throw ApkDownloadException(UpdateMessages.INSECURE_URL)
        }

        // 下载前只清理旧 .part 临时文件，不删除已有的有效 .apk（安装器可能正在读）。
        cleanStalePartFiles(targetFile.parentFile)
        val partFile = File(targetFile.parentFile, targetFile.name + ".part")
        runCatching { if (partFile.exists()) partFile.delete() }

        val request = Request.Builder()
            .url(url)
            // 禁止透明 gzip 转码，保证 Content-Length 与实际字节数可严格比对
            .header("Accept-Encoding", "Identity")
            .header("User-Agent", "798-mini/${BuildConfig.VERSION_NAME}")
            .get()
            .build()

        val call = client.newCall(request)
        val ctx = currentCoroutineContext()
        val completionHandle = ctx.job.invokeOnCompletion { cause ->
            if (cause != null) {
                runCatching { call.cancel() }
            }
        }

        try {
            call.execute().use { response ->
                ctx.ensureActive()
                if (!response.isSuccessful) {
                    throw ApkDownloadException(UpdateMessages.HTTP_FAILED)
                }
                val finalUrl = response.request.url.toString()
                if (!isAllowedHttpsUrl(finalUrl)) {
                    throw ApkDownloadException(UpdateMessages.INSECURE_URL)
                }
                val body = response.body ?: throw ApkDownloadException(UpdateMessages.HTTP_FAILED)
                val contentLength = body.contentLength()

                try {
                    ApkStreamSaver.save(
                        input = body.byteStream(),
                        partFile = partFile,
                        targetFile = targetFile,
                        expectedContentLength = contentLength,
                        isCancelled = { !ctx.isActive || call.isCanceled() },
                        onProgress = onProgress,
                    )
                } catch (e: ApkStreamException) {
                    if (e.error == ApkSaveError.CANCELLED) {
                        throw CancellationException("下载已取消").apply { initCause(e) }
                    }
                    throw ApkDownloadException(e.toUserMessage(), e)
                }
            }
        } catch (e: CancellationException) {
            runCatching { if (partFile.exists()) partFile.delete() }
            throw e
        } catch (e: ApkDownloadException) {
            runCatching { if (partFile.exists()) partFile.delete() }
            throw e
        } catch (e: IOException) {
            runCatching { if (partFile.exists()) partFile.delete() }
            if (!ctx.isActive || call.isCanceled()) {
                throw CancellationException("下载已取消").apply { initCause(e) }
            }
            AppLog.w("UpdateDownload", "下载 IO 异常: ${e.javaClass.simpleName}")
            throw ApkDownloadException(UpdateMessages.NETWORK_FAILED, e)
        } finally {
            completionHandle.dispose()
        }
    }

    private fun ApkStreamException.toUserMessage(): String = when (error) {
        ApkSaveError.EMPTY, ApkSaveError.BAD_HEADER -> UpdateMessages.VERIFY_FAILED
        ApkSaveError.TRUNCATED -> UpdateMessages.TRUNCATED
        ApkSaveError.NETWORK_READ -> UpdateMessages.NETWORK_FAILED
        ApkSaveError.DISK_IO -> UpdateMessages.DISK_FAILED
        ApkSaveError.CANCELLED -> UpdateMessages.NETWORK_FAILED
    }

    companion object {
        fun updateDir(filesDir: File): File = File(filesDir, "updates")

        /** 只清理未完成的 .part 临时文件；绝不清理已下载好的 .apk。 */
        fun cleanStalePartFiles(dir: File?) {
            if (dir == null || !dir.isDirectory) return
            dir.listFiles { f -> f.isFile && f.name.endsWith(".part") }?.forEach { f ->
                runCatching { f.delete() }
            }
        }
    }
}

class ApkDownloadException(val userMessage: String, cause: Throwable? = null) : Exception(userMessage, cause)
