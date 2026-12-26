package com.life798.mini.hellobike.core

import com.life798.mini.hellobike.model.HellobikeAccount
import com.life798.mini.hellobike.model.HellobikeAuthCheck
import com.life798.mini.hellobike.model.HellobikeAuthSignal
import com.life798.mini.hellobike.model.HellobikeException
import com.life798.mini.hellobike.model.HellobikePaymentAttempt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val QUERY_BACKOFF_FIRST = 15_000L
internal const val QUERY_BACKOFF_SECOND = 30_000L
internal const val QUERY_BACKOFF_LATER = 60_000L

/** 失败退避：首次失败等 15s，第二次 30s，之后 60s。 */
internal fun queryBackoffMillis(failures: Int): Long = when {
    failures <= 0 -> 0L
    failures == 1 -> QUERY_BACKOFF_FIRST
    failures == 2 -> QUERY_BACKOFF_SECOND
    else -> QUERY_BACKOFF_LATER
}

/** 自动查询资格：queryBlocked 停止自动轮询；手动查询不受退避/阻断限制。 */
internal fun HellobikePaymentAttempt.autoQueryAllowed(now: Long): Boolean {
    if (queryBlocked) return false
    if (queryFailures <= 0) return true
    val last = lastQueryAtMillis ?: return true
    return now - last >= queryBackoffMillis(queryFailures)
}

internal fun HellobikePaymentAttempt.markQueryBlocked(now: Long): HellobikePaymentAttempt =
    copy(queryBlocked = true, lastQueryAtMillis = now, queryFailures = (queryFailures + 1).coerceAtLeast(1))

internal fun HellobikePaymentAttempt.markQueryFailure(now: Long): HellobikePaymentAttempt =
    copy(lastQueryAtMillis = now, queryFailures = (queryFailures + 1).coerceAtLeast(1))

internal fun HellobikePaymentAttempt.markQueryCleared(): HellobikePaymentAttempt =
    copy(queryBlocked = false, queryFailures = 0)

enum class HellobikeAuthResolution { NotAuth, Recovered, Expired, Indeterminate }

/**
 * 单飞认证复核：403/103 等信号出现时只通过 bikeCheck 复核一次；
 * Valid 视为已恢复，Invalid 才标记登录失效，网络/5xx 等 Indeterminate 不标失效。
 */
internal class HellobikeAuthReconciler(
    private val scope: CoroutineScope,
    private val check: suspend (HellobikeAccount) -> HellobikeAuthCheck,
    private val onExpired: suspend (HellobikeAccount, String) -> Unit,
    private val onLog: (String) -> Unit = {},
) {
    private val mutex = Mutex()
    private var inflight: Pair<HellobikeAccount, Deferred<HellobikeAuthCheck>>? = null

    suspend fun reverify(owner: HellobikeAccount, trigger: String): HellobikeAuthCheck {
        val job = mutex.withLock {
            val existing = inflight?.takeIf { it.first === owner && it.second.isActive }
            if (existing != null) existing.second
            else {
                val created = scope.async {
                    try { check(owner) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { HellobikeAuthCheck.Indeterminate }
                }
                inflight = owner to created
                created
            }
        }
        val result = try { job.await() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { HellobikeAuthCheck.Indeterminate }
        mutex.withLock { if (inflight?.second === job) inflight = null }
        onLog("reverify_${result.name.lowercase()}@$trigger")
        return result
    }

    suspend fun resolve(e: Exception, owner: HellobikeAccount, trigger: String): HellobikeAuthResolution {
        if (e !is HellobikeException || e.authSignal == HellobikeAuthSignal.None) return HellobikeAuthResolution.NotAuth
        return when (reverify(owner, trigger)) {
            HellobikeAuthCheck.Valid -> HellobikeAuthResolution.Recovered
            HellobikeAuthCheck.Invalid -> {
                onExpired(owner, trigger)
                HellobikeAuthResolution.Expired
            }
            HellobikeAuthCheck.Indeterminate -> HellobikeAuthResolution.Indeterminate
        }
    }
}
