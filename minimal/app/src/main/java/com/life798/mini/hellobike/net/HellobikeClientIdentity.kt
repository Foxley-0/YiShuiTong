package com.life798.mini.hellobike.net

import android.content.Context
import android.webkit.WebSettings
import com.life798.mini.hellobike.core.HellobikeSecureStore
import com.life798.mini.hellobike.core.randomUuid
import org.json.JSONObject

/** Official 7.0.75 uses the device WebView UA and an independently persisted 32-character SSID. */
internal class HellobikeClientIdentity(context: Context) {
    private val agent by lazy { WebSettings.getDefaultUserAgent(context.applicationContext) }
    private val store by lazy { HellobikeSecureStore(context.applicationContext, "client-identity") }
    private val sessionId by lazy {
        val saved = runCatching { store.read()?.optString("ssid") }.getOrNull()
        saved?.takeIf { it.matches(Regex("[a-f0-9]{32}")) }
            ?: randomUuid().replace("-", "").also { generated ->
                store.write(JSONObject().put("ssid", generated))
            }
    }
    fun userAgent(): String = agent
    fun ssid(): String = sessionId
}
