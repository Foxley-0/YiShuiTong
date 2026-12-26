package com.life798.mini.ui.devicecard

import com.life798.mini.core.DeviceEntry
import com.life798.mini.core.DevicePrefs
import com.life798.mini.core.DeviceSession
import com.life798.mini.core.Platform
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.laundry.washerDisplayName
import com.life798.mini.hellobike.model.HellobikePhase
import com.life798.mini.hellobike.model.HellobikeSession
import com.life798.mini.hellobike.model.HellobikeSettlement
import com.life798.mini.ui.water.PgWaterState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 把用水、洗衣和骑行会话翻译成 [DeviceCardItem]。骑行只参与当前会话展示。
 *
 * **存储完全没动**：仍然读 `visits_<手机号>` / `pangguai-visits_<手机号>` 那套老 key，
 * 没有新增字段、没有合并 key。平台归属由「这条记录是从哪个 [DevicePrefs] 读出来的」决定，
 * 类型则在读取时按 id 形状 + 名字关键词当场推导 —— 所以老数据一条都不用迁移。
 *
 * 唯一需要接受的代价：设备名字还没回来（异步请求中）时，类型只能保守判成淋浴；
 * 等 `updateName` 把名字补上，下一次读取会自动变回正确图标。因为推导不落盘，错了也不会留下痕迹。
 */
class DeviceSource(
    private val hui798: DevicePrefs,
    private val pangguai: DevicePrefs,
    /**
     * 胖乖设备分类查询：`(编号, 名字) -> categoryCode`。
     *
     * 流水里只存了编号和名字，**没有类型**；而名字经常是 `静4-4热`、`40402` 这种
     * 看不出是饮水还是淋浴的串，靠关键词猜一定会错（实测：`静4-4热` 其实是
     * `category=04` 的饮水机，却因为名字里没有「饮水」二字被判成淋浴）。
     *
     * 真正的分类存在 `pangguai-water-devices` 里（扫码时服务端就返回了），
     * 所以这里注入一个查询函数，按编号去查服务端给的分类 —— 存储格式一个字节都没动。
     */
    private val pgCategoryOf: (id: String, name: String) -> String? = { _, _ -> null },
) {

    /**
     * 最近 7 天。
     *
     * **两个平台合并成一个列表，按时间倒序混排** —— 不分组、不加标题、不排序两次。
     * 这是「一视同仁」的硬指标：用户看到的应该是一条连续的使用流水。
     */
    fun recent(): List<DeviceCardItem> =
        (hui798.recentVisits().toCards(Platform.HUI798) { visitTime(it.at) } +
            pangguai.recentVisits().toCards(Platform.PANGGUAI) { visitTime(it.at) })
            .sortedByDescending { it.at }

    /** 常用设备。同样合并、同样混排，同样不分组。副行只在改过名时才有（显示服务端原名）。 */
    fun favorites(): List<DeviceCardItem> =
        (hui798.favorites().toCards(Platform.HUI798) { it.subName } +
            pangguai.favorites().toCards(Platform.PANGGUAI) { it.subName })
            .sortedByDescending { it.at }

    /**
     * 正在使用。
     *
     * 活跃会话按开始时间升序，骑行结束后的待结算记录排在其后。
     * 所有运行会话都参与常用设备的在用标记，数量限制只在展示层生效。
     */
    fun active(
        hui798Session: DeviceSession?,
        pgWater: PgWaterState?,
        pgLaundry: List<LaundrySession>,
        bikeSessions: List<HellobikeSession> = emptyList(),
    ): List<DeviceCardItem> = buildList {
        hui798Session?.let { s ->
            add(
                DeviceCardItem(
                    platform = Platform.HUI798,
                    deviceId = s.deviceId,
                    kind = inferKind(Platform.HUI798, s.deviceId, s.deviceName.orEmpty()),
                    title = title(Platform.HUI798, s.deviceName.orEmpty(), s.deviceId),
                    startedAt = s.startedAt,
                    at = s.startedAt,
                )
            )
        }

        // 胖乖水：只有真正出水/正在启动时才进卡片。扫完还没点启动（pending）不算「使用中」，
        // 那种状态由扫码页自己的确认卡负责，不要在这里冒充一张「正在使用」。
        pgWater?.device?.takeIf { pgWater.running }?.let { d ->
            add(
                DeviceCardItem(
                    platform = Platform.PANGGUAI,
                    deviceId = d.deviceId.ifBlank { d.sn },
                    kind = kindOfCategory(d.categoryCode),
                    title = title(Platform.PANGGUAI, d.name, d.deviceId.ifBlank { d.sn }),
                    startedAt = pgWater.startedAt,
                    at = pgWater.startedAt ?: 0L,
                )
            )
        }

        // 已完成的洗衣由待取件横幅展示，不占用正在使用的卡位。
        pgLaundry.forEach { s ->
            if (s.running) {
                add(
                    DeviceCardItem(
                        platform = Platform.PANGGUAI,
                        deviceId = s.nqt.ifBlank { s.deviceId },
                        kind = DeviceKind.WASHER,
                        title = washerDisplayName(s.deviceName),
                        // 洗衣机没有「已用时长」的通用口径，用预计结束时间更有意义
                        startedAt = s.startedAtMillis,
                        endAt = s.expectedEndMillis,
                        at = s.startedAtMillis,
                    )
                )
            }
        }
        bikeSessions.forEach { session -> session.toBikeCard()?.let { add(it) } }
        sortBy { it.at }
    }

    // ------------------------------------------------------------------

    private fun List<DeviceEntry>.toCards(
        platform: Platform,
        subtitleOf: (DeviceEntry) -> String?,
    ): List<DeviceCardItem> = map { e ->
        val kind = inferKind(platform, e.id, e.name)
        DeviceCardItem(
            platform = platform,
            deviceId = e.id,
            kind = kind,
            title = title(platform, e.displayName, e.id, kind),
            subtitle = subtitleOf(e),
            at = e.at,
        )
    }

    /**
     * 类型推导：**服务端分类 → id 形状 → 名字关键词**，顺序不能反。
     *
     * 1. 胖乖水设备表里有 `categoryCode` 就以它为准（`04` 饮水 / `08` 淋浴）——
     *    这是唯一来自服务端的权威字段，名字猜不出来的设备全靠它
     * 2. 胖乖 + UUID 形状 = 洗衣机的 NQT 码，这是三种设备里唯一能靠 id 形态确定的
     * 3. 名字含「洗衣」= 洗衣机（兜住 NQT 不规范的情况）
     * 4. 名字含「饮水 / 直饮」= 饮水机
     * 5. 其余一律按淋浴 —— 798 账号目前全部是「水表/淋浴器设备…热水龙头」，
     *    这是覆盖最多的一类，猜错的代价只是图标不对，不影响任何功能
     */
    private fun inferKind(platform: Platform, id: String, name: String): DeviceKind {
        if (platform == Platform.PANGGUAI) {
            pgCategoryOf(id, name)?.let { return kindOfCategory(it) }
            if (NQT.matches(id)) return DeviceKind.WASHER
        }
        return when {
            name.contains("洗衣") -> DeviceKind.WASHER
            name.contains("饮水") || name.contains("直饮") -> DeviceKind.DRINK
            else -> DeviceKind.SHOWER
        }
    }

    /** 胖乖水的 `categoryCode`：`04` 饮水机、`08` 淋浴。这是抓包里确定的字段。 */
    private fun kindOfCategory(code: String): DeviceKind =
        if (code == "04") DeviceKind.DRINK else DeviceKind.SHOWER

    /**
     * 名字前面加平台短前缀：`798-雅三饮水机` / `胖乖-3号楼洗衣机01`。
     *
     * 前缀只解决「这是哪个平台的设备」，**不用于分组**。已经带前缀的不重复加，
     * 避免用户自己把设备改名成 `798-xxx` 之后变成 `798-798-xxx`。
     */
    private fun title(platform: Platform, name: String, id: String): String {
        val short = if (platform == Platform.PANGGUAI) "胖乖" else "798"
        val base = name.ifBlank { id }
        return if (base.startsWith("$short-")) base else "$short-$base"
    }

    /**
     * 按设备类型决定标题前缀：
     * - 胖乖洗衣机（kind == WASHER）：统一 `胖乖洗衣-{原始设备名}`；
     * - 胖乖饮水机 / 淋浴仍为 `胖乖-{设备名}`，798 设备规则不变。
     */
    private fun title(platform: Platform, name: String, id: String, kind: DeviceKind): String =
        if (platform == Platform.PANGGUAI && kind == DeviceKind.WASHER) {
            washerDisplayName(name)
        } else {
            title(platform, name, id)
        }

    private companion object {
        /** 胖乖洗衣机的 NQT 是标准 UUID。 */
        val NQT = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

/** 「正在使用」卡的卡位上限：运行中的设备卡和底部按钮栏共用这三个位置。 */
internal const val HOME_CARD_SLOTS = 3

/**
 * 卡片栏底部的操作行（时钟「最近 7 天」+ 主「开始扫描」按钮）是否显示。
 *
 * 0~2 张设备卡时留在卡片栏里，三张占满后整行让位消失。
 */
internal fun heroActionsVisible(visibleCards: Int): Boolean = visibleCards < HOME_CARD_SLOTS

/** 同时使用多台洗衣机时，优先让用水、洗衣、骑行各有一个位置。 */
internal fun List<DeviceCardItem>.homeCards(): List<DeviceCardItem> {
    if (size <= HOME_CARD_SLOTS) return this
    val chosen = distinctBy {
        when (it.kind) {
            DeviceKind.SHOWER -> DeviceKind.DRINK
            DeviceKind.WASHER_DONE -> DeviceKind.WASHER
            else -> it.kind
        }
    }.toMutableList()
    for (item in this) {
        if (chosen.size == HOME_CARD_SLOTS) break
        if (item !in chosen) chosen.add(item)
    }
    chosen.sortBy { it.at }
    return chosen
}

/** 订单状态来自骑行状态机，只有正常骑行的副行需要按秒刷新。 */
internal fun HellobikeSession.toBikeCard(): DeviceCardItem? {
    if (dismissible) return null
    val timing = phase == HellobikePhase.Riding && !temporarilyLocked && temporaryAction == null
    val pendingAmount = amount?.takeIf {
        phase == HellobikePhase.Ended && settlement == HellobikeSettlement.Pending && it.isNotBlank()
    }
    return DeviceCardItem(
        platform = null,
        deviceId = sessionId,
        kind = DeviceKind.BIKE,
        title = "哈啰单车",
        subtitle = if (pendingAmount == null) title else "$title · ¥$pendingAmount",
        startedAt = startedAtMillis.takeIf { timing },
        at = if (riding) startedAtMillis ?: attemptedAtMillis else Long.MAX_VALUE,
    )
}

/** 最近 7 天用的时间格式：`11-11 21:03`。 */
internal fun visitTime(at: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))
