package com.life798.mini.hellobike

import android.content.Context
import com.life798.mini.hellobike.model.HellobikeService

/** Release 构建禁用虚拟测试注入：不创建 Fake 服务、不使用虚拟账号存储。 */
object VirtualBikeSupport {
    const val TAG = "798/VirtualBike"

    fun install(context: Context) = Unit
    fun createService(context: Context): HellobikeService? = null
    fun accountStoreName(): String = "accounts"
}
