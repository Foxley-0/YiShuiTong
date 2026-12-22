package com.life798.mini.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** 启动门禁的最终落点。 */
enum class StartupDestination { LOGIN, MAIN }

/**
 * 冷启动门禁的判定结果。
 *
 * [accounts] 是判定后的账号表：只有被服务端明确判定为鉴权失效的平台会被清空 token / 置 EXPIRED，
 * 超时、网络错、非鉴权错误一律保持原样。
 */
data class StartupGateResult(
    val accounts: Map<Platform, PlatformSession>,
    val destination: StartupDestination,
    /** 本次是否真的发起了在线校验（离线 / 无 token 时为 false）。 */
    val verifyAttempted: Boolean,
)

/**
 * 冷启动门禁纯逻辑（不依赖 Android / 网络，可注入 verify 做 JVM 单测）。
 *
 * 规则：
 * 1. 本地没有任何 token → 登录页，不发请求；
 * 2. 有 token 但离线 → 跳过过期判定直接进主界面，不发请求；
 * 3. 在线 → 对每个有 token 的平台**并行** verify，单个超时 ≤ [verifyTimeoutMs]；
 * 4. 只有 [isAuthError] 算过期（798: -99/-21，胖乖: 2）；超时 / 网络错 / 非鉴权错误都不算过期；
 * 5. 判定后任一平台有效 → 主界面；全部失效（含双过期）→ 登录页；只失效过期平台。
 */
object StartupGate {

    const val DEFAULT_VERIFY_TIMEOUT_MS = 5_000L

    suspend fun evaluate(
        stored: Map<Platform, PlatformSession>,
        online: Boolean,
        verifyTimeoutMs: Long = DEFAULT_VERIFY_TIMEOUT_MS,
        verify: suspend (Platform, String) -> ApiResult<AccountInfo>,
    ): StartupGateResult {
        val normalized = Platform.entries.associateWith { platform ->
            val s = stored[platform] ?: PlatformSession(platform)
            when {
                s.token.isBlank() -> PlatformSession(
                    platform = platform,
                    phone = s.phone,
                    state = SessionState.EMPTY,
                )
                // 磁盘上有 token 先按有效处理，在线校验失败再改 EXPIRED
                else -> s.copy(state = SessionState.ACTIVE)
            }
        }
        val withToken = normalized.values.filter { it.token.isNotBlank() }
        if (withToken.isEmpty()) {
            return StartupGateResult(normalized, StartupDestination.LOGIN, verifyAttempted = false)
        }
        // 离线：无法确认是否过期，跳过过期条件直接放行
        if (!online) {
            return StartupGateResult(normalized, StartupDestination.MAIN, verifyAttempted = false)
        }

        val outcomes: List<Pair<Platform, ApiResult<AccountInfo>?>> = coroutineScope {
            withToken.map { session ->
                async {
                    val result: ApiResult<AccountInfo>? = try {
                        withTimeoutOrNull(verifyTimeoutMs) {
                            verify(session.platform, session.token)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        // 校验抛异常等同网络错：不算过期
                        null
                    }
                    session.platform to result
                }
            }.awaitAll()
        }

        var accounts = normalized
        for ((platform, result) in outcomes) {
            val current = accounts.getValue(platform)
            accounts = when {
                result is ApiResult.Ok -> accounts + (platform to current.copy(
                    state = SessionState.ACTIVE,
                    uid = result.data.uid.ifBlank { current.uid },
                    phone = result.data.phone.ifBlank { current.phone },
                ))

                result is ApiResult.Err && isAuthError(platform, result.code) -> accounts + (
                    platform to current.copy(
                        token = "",
                        state = SessionState.EXPIRED,
                    )
                    )

                // 超时（null）/ 网络错 / 非鉴权错误：保持有效，不误清
                else -> accounts
            }
        }
        val destination = if (accounts.values.any { it.isActive }) {
            StartupDestination.MAIN
        } else {
            StartupDestination.LOGIN
        }
        return StartupGateResult(accounts, destination, verifyAttempted = true)
    }
}
