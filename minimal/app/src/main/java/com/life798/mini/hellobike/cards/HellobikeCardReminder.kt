package com.life798.mini.hellobike.cards

import com.life798.mini.hellobike.model.HellobikeRideCardState

/** 普通单车骑行卡即将过期阈值：7 天（含第 7 天边界）。 */
internal const val RideCardExpiringWindowSeconds = 604_800L

/** 单车页顶部统一骑行卡条幅的展示语义。 */
internal enum class RideCardBannerKind {
    Hidden,
    NeutralActive,
    Expiring,
    NoCard,
    Uncertain,
}

/**
 * 由骑行卡三态与最近 Active 到期秒数决定条幅：
 * - Active 且剩余 1..604800 秒（含 7 天）→ 黄色即将过期；
 * - Active 且剩余 > 604800 秒 → 中性生效中；
 * - Active 但已过期 / Invalid → 红色暂无可用或已过期；
 * - UnKnown → 红色状态暂未确认 + 重试。
 */
internal fun rideCardBannerKind(
    connected: Boolean,
    authExpired: Boolean,
    restoring: Boolean,
    access: HellobikeRideCardState?,
    expireSecond: Long?,
    nowSeconds: Long,
): RideCardBannerKind {
    if (!connected || authExpired || restoring) return RideCardBannerKind.Hidden
    return when (access) {
        null -> RideCardBannerKind.Hidden
        HellobikeRideCardState.UnKnown -> RideCardBannerKind.Uncertain
        HellobikeRideCardState.Invalid -> RideCardBannerKind.NoCard
        HellobikeRideCardState.Active -> {
            if (expireSecond == null) return RideCardBannerKind.Uncertain
            val remaining = expireSecond - nowSeconds
            when {
                remaining <= 0L -> RideCardBannerKind.NoCard
                remaining <= RideCardExpiringWindowSeconds -> RideCardBannerKind.Expiring
                else -> RideCardBannerKind.NeutralActive
            }
        }
    }
}
