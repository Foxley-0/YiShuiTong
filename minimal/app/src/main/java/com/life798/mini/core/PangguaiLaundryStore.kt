package com.life798.mini.core

import android.content.Context
import com.life798.mini.core.Platform
import com.life798.mini.core.laundry.LaundryPhase
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.laundry.MerchantContact
import org.json.JSONArray
import org.json.JSONObject

/**
 * 胖乖洗衣会话的本地记录。
 *
 * 沿用 `pangguai-` 前缀与双平台隔离：key 是 `pangguai-sessions`，
 * 独立 SP 文件，不写 798 的账本、常用设备或 `DeviceSession`。
 * 用 `commit()` 同步落盘 —— 启动成功后进程立刻被杀，这条记录不能丢。
 *
 * 按 `sessionId` 保存多条，对应参考仓库 `LifeDeviceAccountStore` 的多会话结构。
 */
class PangguaiLaundryStore(context: Context) {

    private val appContext = context.applicationContext

    /** 胖乖专属文件名，和 `mini_pangguai_water` / `mini_pangguai` 保持一致。 */
    private val sp = appContext.getSharedPreferences("mini_pangguai_laundry", Context.MODE_PRIVATE)

    /** 旧版本用的 SP 文件，首次读取时把数据迁到新文件，迁移后旧 key 清掉。 */
    private val legacySp by lazy {
        appContext.getSharedPreferences("mini_laundry", Context.MODE_PRIVATE)
    }

    /** 所有胖乖数据 key 统一带 `pangguai-` 前缀，避免和 798 数据串号。 */
    private val key = Platform.PANGGUAI.prefix + "sessions"

    private fun raw(): String? {
        sp.getString(key, null)?.let { return it }
        val legacy = runCatching { legacySp.getString(key, null) }.getOrNull() ?: return null
        sp.edit().putString(key, legacy).commit()
        legacySp.edit().remove(key).apply()
        return legacy
    }

    fun load(): List<LaundrySession> = runCatching {
        val raw = raw() ?: return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            runCatching { read(arr.getJSONObject(i)) }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun save(sessions: List<LaundrySession>) {
        val arr = JSONArray()
        sessions.forEach { arr.put(write(it)) }
        sp.edit().putString(key, arr.toString()).commit()
    }

    fun clear() {
        sp.edit().remove(key).commit()
    }

    private fun write(s: LaundrySession): JSONObject = JSONObject()
        .put("sessionId", s.sessionId)
        .put("orderNo", s.orderNo)
        .put("orderPhone", s.orderPhone)
        .put("deviceId", s.deviceId)
        .put("nqt", s.nqt)
        .put("deviceName", s.deviceName)
        .put("skuId", s.skuId)
        .put("skuName", s.skuName)
        .put("shopName", s.shopName)
        .put("price", s.price)
        .put("minutes", s.minutes)
        .put("phase", s.phase.name)
        .put("startedAt", s.startedAtMillis)
        .put("createdAt", s.createdAtMillis ?: 0L)
        .put("expectedEnd", s.expectedEndMillis ?: 0L)
        .put("finishedAt", s.finishedAtMillis ?: 0L)
        .put("pickedUpAt", s.pickedUpAtMillis ?: 0L)
        .put("endNotifiedAt", s.endNotifiedAtMillis ?: 0L)
        .put(
            "contacts",
            JSONArray().apply {
                s.contacts.forEach { c ->
                    put(
                        JSONObject()
                            .put("phone", c.phone)
                            .put("label", c.label)
                            .put("description", c.description)
                    )
                }
            }
        )

    private fun read(o: JSONObject): LaundrySession {
        val phase = runCatching { LaundryPhase.valueOf(o.optString("phase")) }
            .getOrDefault(LaundryPhase.Starting)
        val finishedAt = o.optLong("finishedAt", 0L).takeIf { it > 0 }
        val expectedEnd = o.optLong("expectedEnd", 0L).takeIf { it > 0 }
        val startedAt = o.optLong("startedAt", System.currentTimeMillis())
        // 老数据没有 endNotifiedAt：已经结束的单视为早就提醒过，避免升级后把历史订单重新弹一遍
        val legacyNotified = if (!o.has("endNotifiedAt") && phase == LaundryPhase.Ended) {
            finishedAt ?: expectedEnd ?: startedAt
        } else {
            null
        }
        return LaundrySession(
            sessionId = o.optString("sessionId").ifBlank { java.util.UUID.randomUUID().toString() },
            orderNo = o.optString("orderNo"),
            orderPhone = o.optString("orderPhone"),
            deviceId = o.optString("deviceId"),
            nqt = o.optString("nqt"),
            deviceName = o.optString("deviceName"),
            skuId = o.optString("skuId"),
            skuName = o.optString("skuName"),
            shopName = o.optString("shopName"),
            price = o.optString("price").ifBlank { "0.00" },
            minutes = o.optInt("minutes", 0),
            phase = phase,
            startedAtMillis = startedAt,
            createdAtMillis = o.optLong("createdAt", 0L).takeIf { it > 0 },
            expectedEndMillis = expectedEnd,
            finishedAtMillis = finishedAt,
            pickedUpAtMillis = o.optLong("pickedUpAt", 0L).takeIf { it > 0 },
            endNotifiedAtMillis = o.optLong("endNotifiedAt", 0L).takeIf { it > 0 } ?: legacyNotified,
            contacts = o.optJSONArray("contacts")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    val c = arr.optJSONObject(i) ?: return@mapNotNull null
                    val phone = c.optString("phone").trim()
                    if (phone.isBlank()) null
                    else MerchantContact(
                        phone = phone,
                        label = c.optString("label"),
                        description = c.optString("description"),
                    )
                }
            }.orEmpty(),
        )
    }
}
