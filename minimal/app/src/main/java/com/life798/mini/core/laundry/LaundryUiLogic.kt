package com.life798.mini.core.laundry

/**
 * 洗衣记录 / 状态页的纯展示逻辑（不依赖 Android，便于 JVM 单测）。
 *
 * 不改任何存储格式、TTL、通知或轮询规则，只负责「怎么显示」。
 */
object LaundryUiLogic {

    /**
     * 洗衣记录页只收终态：已完成（含未取衣）与已关闭，按开始时间倒序。
     * 进行中的会话不进记录页。
     */
    fun historyRecords(sessions: List<LaundrySession>): List<LaundrySession> = sessions
        .filter { it.phase == LaundryPhase.Ended || it.phase == LaundryPhase.Closed }
        .sortedByDescending { it.startedAtMillis }

    /** 记录列表 / 详情结果头文案：待取衣 / 已完成 / 已关闭。 */
    fun recordStatusLabel(session: LaundrySession): String = when {
        session.phase == LaundryPhase.Ended && session.pickedUpAtMillis == null -> "待取衣"
        session.phase == LaundryPhase.Ended -> "已完成"
        session.phase == LaundryPhase.Closed -> "已关闭"
        else -> session.statusLabel
    }

    /**
     * 状态页横向进度：
     * - 已完成：100%（1f）；
     * - 已关闭：0f（不可冒用 100%）；
     * - 运行中且起止时间有效（expectedEnd > startedAt > 0）：按经过时间计算确定进度；
     * - 运行中缺预计结束时间 / 时长无效：返回 null 表示不确定态，不造假。
     */
    fun progress(session: LaundrySession, now: Long): Float? {
        return when (session.phase) {
            LaundryPhase.Ended -> 1f
            LaundryPhase.Closed -> 0f
            LaundryPhase.Starting, LaundryPhase.Running -> {
                val expected = session.expectedEndMillis ?: return null
                val start = session.startedAtMillis
                if (start <= 0L || expected <= start) return null
                ((now - start).toFloat() / (expected - start).toFloat()).coerceIn(0f, 1f)
            }
        }
    }
}

/**
 * 胖乖洗衣机展示名：`胖乖洗衣-{原始设备名}`。
 *
 * 只作用于展示层，**不修改** [LaundrySession.deviceName]、本地存储或服务端原始设备名，
 * 也不写死任何具体设备名：
 * - 已以 `胖乖洗衣-` 开头的原始名不重复添加前缀；
 * - 空白（含纯空格）兜底为 `胖乖洗衣`；
 * - 其余非空名称去掉首尾空白后加上 `胖乖洗衣-` 前缀。
 */
fun washerDisplayName(raw: String): String {
    val name = raw.trim()
    return when {
        name.isEmpty() -> "胖乖洗衣"
        name.startsWith("胖乖洗衣-") -> name
        else -> "胖乖洗衣-$name"
    }
}
