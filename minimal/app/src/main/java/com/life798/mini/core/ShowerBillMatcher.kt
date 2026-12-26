package com.life798.mini.core

import com.life798.mini.net.SettleBill

internal data class ShowerBillMatch(
    val bill: SettleBill?,
    val matchedBy: String?,
    val waterCount: Int,
    val inWindowCount: Int,
)

internal fun matchShowerBill(
    pending: PendingShowerSettlement,
    bills: List<SettleBill>,
    nextUseStartedAt: Long? = null,
): ShowerBillMatch {
    val session = pending.session
    val water = bills.filter { it.isWater }
    // 后台被杀时，首次确认结束可能比真实关水晚很多，时间窗从本次开水算起。
    val afterStart = session.startedAt - CLOCK_TOLERANCE_MS
    val beforeNext = minOf(pending.expiresAt, nextUseStartedAt ?: Long.MAX_VALUE)
    val inWindow = water.filter { it.at > 0 && it.at >= afterStart && it.at < beforeNext }
        .sortedBy { it.at }
    val byId = inWindow.firstOrNull { it.deviceId == session.deviceId }
    val byName = inWindow.firstOrNull {
        it.deviceId == null && sameDeviceName(it.deviceName, session.deviceName)
    }
    val anonymous = inWindow.singleOrNull()?.takeIf {
        it.deviceId == null && it.deviceName.isNullOrBlank() &&
            it.at >= pending.endedAt - ANONYMOUS_WINDOW_MS &&
            it.at <= pending.endedAt + ANONYMOUS_WINDOW_MS
    }
    return when {
        byId != null -> ShowerBillMatch(byId, "编号", water.size, inWindow.size)
        byName != null -> ShowerBillMatch(byName, "名称", water.size, inWindow.size)
        anonymous != null -> ShowerBillMatch(anonymous, "时间窗口", water.size, inWindow.size)
        else -> ShowerBillMatch(null, null, water.size, inWindow.size)
    }
}

private fun sameDeviceName(a: String?, b: String?): Boolean {
    val left = a?.lowercase()?.replace(DEVICE_NAME_NOISE, "").orEmpty()
    val right = b?.lowercase()?.replace(DEVICE_NAME_NOISE, "").orEmpty()
    return left.isNotEmpty() && left == right
}

private const val CLOCK_TOLERANCE_MS = 5_000L
private const val ANONYMOUS_WINDOW_MS = 90_000L
private val DEVICE_NAME_NOISE = Regex("""[\s\-_·（）()【】\[\]]""")
