package com.life798.mini.hellobike.net

import com.life798.mini.hellobike.model.HellobikeException
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

internal class HttpResponse(val status: Int, val text: String)

internal fun interface HttpTransport {
    suspend fun post(url: String, action: String, body: String, contentType: String): HttpResponse
}

internal class OkHttpTransport(private val userAgent: () -> String) : HttpTransport {
    // 首次后台请求时才初始化 TLS，冷启动读取账号时仅构造轻量的 transport。
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    override suspend fun post(url: String, action: String, body: String, contentType: String): HttpResponse = suspendCancellableCoroutine { result ->
        val builder = Request.Builder()
            .url(url)
            .header("inner_action", action)
            .post(body.toRequestBody(contentType.toMediaType()))
        userAgent().takeIf(String::isNotBlank)?.let { builder.header("User-Agent", it) }
        val request = builder.build()
        val call = http.newCall(request)
        result.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (result.isActive) result.resumeWithException(e)
            }

            override fun onResponse(call: Call, response: Response) {
                val data = try {
                    response.use {
                        if (it.isRedirect || it.code >= 500) return@use HttpResponse(it.code, "")
                        val source = it.body?.source() ?: throw HellobikeException("未收到哈啰响应，请刷新状态")
                        if (source.request(3_145_729L)) throw HellobikeException("哈啰响应过大，请刷新状态")
                        HttpResponse(it.code, source.readUtf8())
                    }
                } catch (e: Exception) {
                    val failure = when (e) {
                        is HellobikeException, is IOException -> e
                        else -> HellobikeException("读取哈啰响应失败，请刷新状态")
                    }
                    if (result.isActive) result.resumeWithException(failure)
                    return
                }
                if (result.isActive) result.resume(data)
            }
        })
    }
}
