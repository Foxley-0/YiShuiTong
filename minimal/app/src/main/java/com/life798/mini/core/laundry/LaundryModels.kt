package com.life798.mini.core.laundry

/**
 * 胖乖洗衣的运行态模型。
 *
 * 移植自 Mercury000/HUEL-yktwx 的 `LaundryModels`（GPL-3.0，作者已授权直接使用），
 * 按本工程范围精简：只保留启动后的运行 / 完成判定，待支付、再次支付等阶段留待后续。
 *
 * 状态语义来自该仓库的 HAR 核验结论，非常重要：
 * - `orderStatus=2` 是**运行中**，`completeTime` 是**预计**结束时间（启动阶段就返回）；
 * - `orderStatus=3` + `finishTime` 才是**真正完成**；
 * - `orderStatus=1` 是已关闭，`0` 是待支付；
 * - 倒计时归零**不能**代替服务端完成确认；`supportAppUserFinish=false`，不做「结束洗衣」。
 */
enum class LaundryPhase { Starting, Running, Ended, Closed }

data class MerchantContact(val phone: String, val label: String, val description: String = "")

/** `/order/detail` 里本功能需要的字段。时间一律按 Asia/Shanghai 解析成毫秒。 */
data class LaundryReading(
    val orderNo: String,
    val orderId: String,
    val deviceId: String,
    val skuId: String,
    val status: Int?,
    val price: String,
    val program: String,
    val minutes: Int?,
    val paidAtMillis: Long?,
    val expectedEndMillis: Long?,
    val finishedAtMillis: Long?,
    val createdAtMillis: Long?,
    val deviceName: String,
    val shopName: String,
    val payTypeName: String,
    val feature: String,
    val contacts: List<MerchantContact>,
)

/**
 * 一次洗衣会话。按 `sessionId` 区分，允许同时洗多台。
 * 落盘在 `PangguaiLaundryStore`，与 798 的 `DeviceSession` 完全分开。
 */
data class LaundrySession(
    val sessionId: String = java.util.UUID.randomUUID().toString(),
    val orderNo: String,
    /** 下单时登录的胖乖账号手机号；老记录缺失时尝试用当前账号回填。 */
    val orderPhone: String = "",
    val deviceId: String,
    /**
     * 设备二维码里的 NQT。
     *
     * [deviceId] 是服务端的 goodsId，**不能拿来重放扫码**：`prepare` 走的是
     * `/goods/scan?nqt=`，goodsId 在那儿查不到东西。卡片上点这台洗衣机时要重新
     * 走一遍识别，所以必须把原码留住。
     */
    val nqt: String = "",
    val deviceName: String,
    val skuId: String = "",
    val skuName: String = "",
    val shopName: String = "",
    val price: String = "0.00",
    val minutes: Int = 0,
    val phase: LaundryPhase = LaundryPhase.Starting,
    val startedAtMillis: Long = System.currentTimeMillis(),
    val expectedEndMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    val createdAtMillis: Long? = null,
    /** 用户点过「已取衣 / 已处理」的时间；非空表示横幅提醒已清，但记录仍保留在「洗衣记录」里。 */
    val pickedUpAtMillis: Long? = null,
    /** 结束通知已发出的时间；null 表示洗衣刚结束、还没发「衣服可以取了」。 */
    val endNotifiedAtMillis: Long? = null,
    // 进状态页会刷新订单详情，商家电话只随本单保存在内存中。
    val contacts: List<MerchantContact> = emptyList(),
) {
    /** 仍需在卡片上显示、且需要继续轮询的状态。已完成/已关闭保留展示但不轮询。 */
    val running: Boolean get() = phase == LaundryPhase.Starting || phase == LaundryPhase.Running

    /** 用户已点过「已取衣 / 已处理」：不再出现在首页待取衣横幅，但保留在历史记录中。 */
    val pickedUp: Boolean get() = pickedUpAtMillis != null

    val statusLabel: String
        get() = when (phase) {
            LaundryPhase.Starting -> "正在启动"
            LaundryPhase.Running -> "洗衣中"
            LaundryPhase.Ended -> "已完成"
            LaundryPhase.Closed -> "已关闭"
        }

    val displayName: String
        get() = listOf(deviceName, skuName).filter { it.isNotBlank() }
            .joinToString(" · ").ifBlank { "胖乖洗衣机" }
}
