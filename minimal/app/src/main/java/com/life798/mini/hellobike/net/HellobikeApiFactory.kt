package com.life798.mini.hellobike.net

import android.content.Context
import com.life798.mini.core.AppLog
import com.life798.mini.hellobike.model.HellobikeService

internal object HellobikeApiFactory {
    fun create(context: Context): HellobikeService {
        val app = context.applicationContext
        val identity = HellobikeClientIdentity(app)
        return HellobikeApi(
            log = { warning, message ->
                if (warning) AppLog.w("Api", message) else AppLog.d("Api", message)
            },
            client = OkHttpTransport(identity::userAgent),
            userAgent = identity::userAgent,
            ssid = identity::ssid,
            alipayInstalled = { app.packageManager.getLaunchIntentForPackage("com.eg.android.AlipayGphone") != null },
        )
    }
}
