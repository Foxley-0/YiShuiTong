package com.life798.mini

import android.app.Application
import android.os.Bundle
import android.util.Log
import com.life798.mini.core.AppLog
import com.umeng.commonsdk.UMConfigure
import com.umeng.message.PushAgent
import com.umeng.message.api.UPushRegisterCallback
import com.umeng.umcrash.UMCrash

/**
 * 应用入口。
 *
 * 初始化顺序：应用内日志 → 友盟统计/APM/推送。
 * 友盟只保留基础统计所需信息：关闭应用列表、ICCID、WiFi MAC 采集。
 */
class App : Application() {

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        com.life798.mini.hellobike.VirtualBikeSupport.install(this)

        UMConfigure.setLogEnabled(BuildConfig.DEBUG)
        // 只保留统计基础能力，关闭扩展采集项
        UMConfigure.enableAplCollection(false)
        UMConfigure.enableIccidCollection(false)
        UMConfigure.enableWiFiMacCollection(false)
        UMConfigure.preInit(this, UMENG_APPKEY, UMENG_CHANNEL)

        Thread {
            // APM 配置必须在 UMConfigure.init 之前
            val bundle = Bundle().apply {
                putBoolean(UMCrash.KEY_ENABLE_CRASH_JAVA, true)
                putBoolean(UMCrash.KEY_ENABLE_CRASH_NATIVE, true)
                putBoolean(UMCrash.KEY_ENABLE_ANR, true)
                putBoolean(UMCrash.KEY_ENABLE_PA, true)
                putBoolean(UMCrash.KEY_ENABLE_LAUNCH, true)
                putBoolean(UMCrash.KEY_ENABLE_MEM, true)
                putBoolean(UMCrash.KEY_ENABLE_NET, true)
                putBoolean(UMCrash.KEY_ENABLE_PAGE, true)
                putBoolean(UMCrash.KEY_ENABLE_POWER, true)
                putBoolean(UMCrash.KEY_ENABLE_CODE_LOG, true)
                putBoolean(UMCrash.KEY_ENABLE_MEMLEAK, true)
                putLong(UMCrash.KEY_PA_TIMEOUT_TIME, 2000L)
            }
            UMCrash.initConfig(bundle)

            UMConfigure.init(
                this,
                UMENG_APPKEY,
                UMENG_CHANNEL,
                UMConfigure.DEVICE_TYPE_PHONE,
                BuildConfig.UMENG_MESSAGE_SECRET
            )

            PushAgent.getInstance(applicationContext).register(object : UPushRegisterCallback {
                override fun onSuccess(deviceToken: String) {
                    Log.i("UmengPush", "deviceToken: $deviceToken")
                }

                override fun onFailure(errCode: String, errDesc: String) {
                    Log.e("UmengPush", "register failed: $errCode $errDesc")
                }
            })
        }.start()
    }

    private companion object {
        const val UMENG_APPKEY = "6b293fb640f6653948954ff2"
        const val UMENG_CHANNEL = "github"
    }
}
