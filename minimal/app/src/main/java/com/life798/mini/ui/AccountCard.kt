package com.life798.mini.ui

import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.core.PlatformSession
import com.life798.mini.core.SessionState
import com.life798.mini.hellobike.core.HellobikeUiState
import com.life798.mini.hellobike.core.LifeAccountConnection
import com.life798.mini.hellobike.core.LifeAccountStatus
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 设置页的一张账号卡片。
 *
 * 只显示状态与一个主操作，不做平台切换 ——
 * 两个账号是并列关系，不是「二选一」。
 */
@Composable
fun AccountCard(
    account: PlatformSession,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    AccountRow(
        label = account.platform.label,
        state = account.state,
        subtitle = when {
            account.state == SessionState.EXPIRED && account.phone.isNotBlank() ->
                "${maskPhone(account.phone)} · 登录已失效"
            account.state == SessionState.EXPIRED -> "登录已失效"
            account.phone.isNotBlank() -> maskPhone(account.phone)
            else -> "未登录"
        },
        onLogin = onLogin,
        onLogout = onLogout,
    )
}

/** 哈啰账号使用独立凭据和校验状态，但沿用设置页的账号行样式与单按钮三态。 */
@Composable
internal fun HellobikeAccountCard(
    state: HellobikeUiState,
    connection: LifeAccountConnection,
    onLogin: () -> Unit,
    onRetryRestore: () -> Unit,
    onLogout: () -> Unit,
) {
    val accountState = when {
        connection.status == LifeAccountStatus.Expired -> SessionState.EXPIRED
        state.connected -> SessionState.ACTIVE
        else -> SessionState.EMPTY
    }
    val subtitle = when {
        state.restoring -> "正在读取账号"
        state.restoreFailed -> "账号读取失败"
        connection.status == LifeAccountStatus.Expired ->
            listOf(state.connectedPhone, "登录已失效").filter(String::isNotBlank).joinToString(" · ")
        state.connected -> state.connectedPhone
        else -> "未登录"
    }
    AccountRow(
        label = "哈啰单车",
        state = accountState,
        subtitle = subtitle,
        error = (state.accountError ?: connection.error)
            ?.takeIf { state.restoreFailed || connection.status == LifeAccountStatus.Expired },
        loginEnabled = !state.restoring,
        loginLabel = if (state.restoring) "读取中…" else if (accountState == SessionState.EXPIRED) "重新登录" else "登录",
        onLogin = onLogin,
        onLogout = onLogout,
        onRetryRestore = onRetryRestore.takeIf { state.restoreFailed },
    )
}

@Composable
private fun AccountRow(
    label: String,
    state: SessionState,
    subtitle: String,
    error: String? = null,
    loginEnabled: Boolean = true,
    loginLabel: String = if (state == SessionState.EXPIRED) "重新登录" else "登录",
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onRetryRestore: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressMotion(scale = 0.985f)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    fontSize = 16.sp,
                    color = MiuixTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(8.dp))
                StatusBadge(state)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = if (state == SessionState.EXPIRED) {
                    MiuixTheme.colorScheme.error
                } else {
                    MiuixTheme.colorScheme.onSurfaceSecondary
                },
            )
            if (error != null) {
                Spacer(Modifier.height(3.dp))
                Text(error, fontSize = 11.sp, color = MiuixTheme.colorScheme.error)
            }
        }

        AnimatedContent(
            targetState = if (onRetryRestore != null) "retry" else state.name,
            transitionSpec = { fadeIn(tween(AppMotion.fadeInMs)) togetherWith fadeOut(tween(AppMotion.fadeOutMs)) },
            label = "accountAction",
        ) { action ->
            when (action) {
                "retry" -> TextButton(
                    text = "重新读取",
                    onClick = { onRetryRestore?.invoke() },
                    colors = ButtonDefaults.textButtonColors(
                        color = Color.Transparent,
                        textColor = MiuixTheme.colorScheme.primary,
                    ),
                )
                SessionState.ACTIVE.name -> TextButton(
                    text = "退出登录",
                    onClick = onLogout,
                    colors = ButtonDefaults.textButtonColors(
                        color = Color.Transparent,
                        textColor = MiuixTheme.colorScheme.error,
                    ),
                )
                SessionState.EXPIRED.name, SessionState.EMPTY.name -> TextButton(
                    text = loginLabel,
                    enabled = loginEnabled,
                    onClick = onLogin,
                    colors = ButtonDefaults.textButtonColors(
                        color = Color.Transparent,
                        textColor = MiuixTheme.colorScheme.primary,
                    ),
                )
                else -> Unit
            }
        }
    }
}

@Composable
private fun StatusBadge(state: SessionState) {
    val label = when (state) {
        SessionState.ACTIVE -> "已登录"
        SessionState.EXPIRED -> "已失效"
        SessionState.EMPTY -> "未登录"
    }
    val targetColor = when (state) {
        SessionState.ACTIVE -> "已登录" to MiuixTheme.colorScheme.primary
        SessionState.EXPIRED -> "已失效" to MiuixTheme.colorScheme.error
        SessionState.EMPTY -> "未登录" to MiuixTheme.colorScheme.onSurfaceSecondary
    }.second
    val color by animateColorAsState(targetColor, tween(AppMotion.colorMs), label = "accountStatus")
    Text(
        text = label,
        fontSize = 11.sp,
        color = color,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** 设置页不展示完整号码：截图、录屏、给别人看设置时都不泄号。 */
private fun maskPhone(phone: String): String =
    if (phone.length == 11) "${phone.take(3)}****${phone.takeLast(4)}" else phone
