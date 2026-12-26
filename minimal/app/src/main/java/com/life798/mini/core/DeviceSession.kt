package com.life798.mini.core

import android.content.Context
import org.json.JSONObject

/** 当前正在用水的会话，sessionTime 是服务端用于区分同一台设备不同会话的 gene.time。 */
data class DeviceSession(
    val deviceId: String,
    val deviceName: String?,
    val startedAt: Long,
    val sessionTime: Long?,
) {
    fun sameUse(other: DeviceSession): Boolean =
        deviceId == other.deviceId && startedAt == other.startedAt
}

/** 保留首次确认结束时的时间，重启服务时沿用同一查账窗口。 */
internal data class PendingShowerSettlement(
    val session: DeviceSession,
    val owner: String,
    val endedAt: Long,
) {
    val expiresAt: Long get() = endedAt + TTL_MS

    companion object {
        const val TTL_MS = 10 * 60_000L
    }
}

/** 运行中的会话和待结算记录共用一个 SharedPreferences 事务。 */
class DeviceSessionStore(
    context: Context,
    platform: Platform = Platform.HUI798,
) {
    private val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keySession = "${platform.prefix}current"
    private val pendingPrefix = "${platform.prefix}pending:"

    fun load(): DeviceSession? = sp.getString(keySession, null)?.let { raw ->
        runCatching { JSONObject(raw).readSession() }.getOrNull()
    }

    fun save(session: DeviceSession) = synchronized(lock) {
        sp.edit().putString(keySession, session.toJson().toString()).commit()
    }

    /** 异步返回的名称或会话标识只能更新仍在运行的同一次用水。 */
    fun updateActive(session: DeviceSession, update: (DeviceSession) -> DeviceSession): DeviceSession? =
        synchronized(lock) {
            val active = load()?.takeIf { it.sameUse(session) } ?: return@synchronized null
            update(active).takeIf { save(it) }
        }

    fun clear(session: DeviceSession? = null, includePending: Boolean = false) = synchronized(lock) {
        val edit = sp.edit()
        if (session == null || load()?.sameUse(session) == true) edit.remove(keySession)
        if (includePending) sp.all.keys.filter { it.startsWith(pendingPrefix) }.forEach(edit::remove)
        edit.commit()
    }

    internal fun moveToPending(session: DeviceSession, owner: String, endedAt: Long): Boolean =
        synchronized(lock) {
            val active = load()?.takeIf { it.sameUse(session) } ?: return@synchronized false
            val key = pendingKey(active)
            val raw = active.toJson().put("owner", owner).put("endedAt", endedAt).toString()
            if (sp.edit().putString(key, raw).remove(keySession).commit()) {
                AppLog.i(TAG, "待结算已保存 endedAt=$endedAt")
                true
            } else {
                // commit 失败仍会更新内存，恢复运行记录以便下一轮重新尝试落盘。
                sp.edit().putString(keySession, active.toJson().toString()).remove(key).commit()
                AppLog.w(TAG, "待结算写入失败，保留运行记录")
                false
            }
        }

    internal fun pending(now: Long = System.currentTimeMillis()): List<PendingShowerSettlement> =
        synchronized(lock) {
            val edit = sp.edit()
            var removed = 0
            val entries = sp.all.mapNotNull { (key, value) ->
                if (!key.startsWith(pendingPrefix)) return@mapNotNull null
                val record = runCatching {
                    val obj = JSONObject(value as String)
                    val session = obj.readSession() ?: return@runCatching null
                    val endedAt = obj.getLong("endedAt")
                    PendingShowerSettlement(session, obj.getString("owner"), endedAt)
                }.getOrNull()
                if (record == null || now >= record.expiresAt) {
                    edit.remove(key)
                    removed++
                    null
                } else {
                    record
                }
            }
            if (removed > 0) {
                if (edit.commit()) AppLog.i(TAG, "清理过期或损坏的待结算记录 count=$removed")
                else AppLog.w(TAG, "待结算过期清理写入失败 count=$removed")
            }
            entries.sortedBy { it.session.startedAt }
        }

    internal fun complete(record: PendingShowerSettlement): Boolean = synchronized(lock) {
        val key = pendingKey(record.session)
        val raw = sp.getString(key, null) ?: return@synchronized false
        if (sp.edit().remove(key).commit()) return@synchronized true
        sp.edit().putString(key, raw).commit()
        AppLog.w(TAG, "结算清理写入失败，保留待结算记录")
        false
    }

    private fun pendingKey(session: DeviceSession): String =
        "$pendingPrefix${session.startedAt}:${session.deviceId}"

    private fun DeviceSession.toJson(): JSONObject = JSONObject()
        .put("id", deviceId)
        .put("at", startedAt)
        .apply {
            deviceName?.let { put("name", it) }
            sessionTime?.let { put("st", it) }
        }

    private fun JSONObject.readSession(): DeviceSession? {
        val id = optString("id").takeIf { it.isNotBlank() } ?: return null
        return DeviceSession(
            deviceId = id,
            deviceName = optString("name").takeIf { it.isNotBlank() },
            startedAt = optLong("at", 0L),
            sessionTime = optLong("st", 0L).takeIf { it > 0L },
        )
    }

    private companion object {
        const val TAG = "SessionWatch"
        const val PREFS = "device_session"
        val lock = Any()
    }
}

internal val PlatformSession.settlementOwner: String get() = phone.ifBlank { uid }
