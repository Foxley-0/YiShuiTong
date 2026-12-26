package com.life798.mini.ui

import com.life798.mini.ui.motion.AppMotion
import com.life798.mini.ui.motion.pressMotion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.core.Platform
import com.life798.mini.hellobike.core.HellobikeViewModel
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 设置页：三个独立账号、骑行卡分区和通用入口。
 *
 * 账号区是三张并列的卡片，各自独立显示状态、独立操作：
 * - 已登录 → 退出登录
 * - 未登录 → 登录
 * - 已失效 → 重新登录
 */
@Composable
fun SettingsScreen(
    state: UiState,
    bottomInset: Dp,
    onOpenAppearance: () -> Unit,
    onOpenAbout: () -> Unit,
    onOpenBillData: () -> Unit,
    onAddAccount: (Platform) -> Unit,
    onLogout: (Platform) -> Unit,
    bikeModel: HellobikeViewModel,
    onOpenBikeCards: () -> Unit,
    onOpenBikeLogin: () -> Unit,
) {
    var logoutTarget by remember { mutableStateOf<Platform?>(null) }
    var showBikeLogoutDialog by remember { mutableStateOf(false) }
    var showNotifyDialog by remember { mutableStateOf(false) }
    val bikeState by bikeModel.state.collectAsState()
    val bikeConnection by bikeModel.accountConnection.collectAsState()
    val bikeCards by bikeModel.cards.state.collectAsState()
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val context = LocalContext.current
    val notifyEnabled = rememberNotificationsEnabled()

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = "设置",
            largeTitle = "设置",
            color = Color.Transparent,
            scrollBehavior = scrollBehavior
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .overScrollVertical()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 4.dp,
                bottom = bottomInset + 20.dp
            )
        ) {
            item {
                SmallTitle(text = "账号", modifier = Modifier.fillMaxWidth())
                Card(modifier = Modifier.fillMaxWidth().animateContentSize(AppMotion.layout())) {
                    AccountCard(
                        account = state.account(Platform.HUI798),
                        onLogin = { onAddAccount(Platform.HUI798) },
                        onLogout = { logoutTarget = Platform.HUI798 },
                    )
                    HorizontalDivider()
                    AccountCard(
                        account = state.account(Platform.PANGGUAI),
                        onLogin = { onAddAccount(Platform.PANGGUAI) },
                        onLogout = { logoutTarget = Platform.PANGGUAI },
                    )
                    HorizontalDivider()
                    HellobikeAccountCard(
                        state = bikeState,
                        connection = bikeConnection,
                        onLogin = onOpenBikeLogin,
                        onRetryRestore = bikeModel::retryRestore,
                        onLogout = { showBikeLogoutDialog = true },
                    )
                }

                Spacer(Modifier.height(6.dp))
                Text(
                    text = "三个账号分别保存，登录和订单状态互不影响。",
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )

                Spacer(Modifier.height(16.dp))

                SmallTitle(text = "骑行卡", modifier = Modifier.fillMaxWidth())
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "我的骑行卡",
                        summary = if (bikeState.connected) "查看已开通的骑行卡和购卡记录" else "登录哈啰账号后查看骑行卡",
                        modifier = Modifier.pressMotion(scale = 0.985f),
                        onClick = if (bikeState.connected) onOpenBikeCards else onOpenBikeLogin,
                    )
                }

                Spacer(Modifier.height(16.dp))

                SmallTitle(text = "通用", modifier = Modifier.fillMaxWidth())
                Card(modifier = Modifier.fillMaxWidth()) {
                    ArrowPreference(
                        title = "账单数据",
                        summary = "导出备份、从文件恢复（按手机号校验）",
                        modifier = Modifier.pressMotion(scale = 0.985f),
                        onClick = onOpenBillData
                    )
                    HorizontalDivider()
                    ArrowPreference(
                        title = "外观",
                        summary = "深浅模式、配色与底栏样式",
                        modifier = Modifier.pressMotion(scale = 0.985f),
                        onClick = onOpenAppearance
                    )
                    HorizontalDivider()
                    ArrowPreference(
                        title = "通知权限",
                        summary = if (notifyEnabled) "已开启" else "未开启，点击前往系统设置开启",
                        modifier = Modifier.pressMotion(scale = 0.985f),
                        onClick = {
                            if (notifyEnabled) {
                                openNotificationSettings(context)
                            } else {
                                showNotifyDialog = true
                            }
                        }
                    )
                    HorizontalDivider()
                    ArrowPreference(
                        title = "关于",
                        summary = "版本信息与开源许可",
                        modifier = Modifier.pressMotion(scale = 0.985f),
                        onClick = onOpenAbout
                    )
                }
            }
        }

        if (showNotifyDialog) {
            NotifyPermissionDialog(
                secondaryLabel = "下次再说",
                onSecondary = { showNotifyDialog = false },
                onOpenSettings = {
                    showNotifyDialog = false
                    openNotificationSettings(context)
                },
                onDismissRequest = { showNotifyDialog = false },
            )
        }

        if (showBikeLogoutDialog) {
            val hasRidingSession = bikeState.sessions.any { it.riding }
            val hasPendingRide = bikeState.sessions.any { !it.dismissible }
            val hasPendingCardPayment = bikeCards.purchase?.let { !it.paid || it.attempt != null } == true
            val hasUnconfirmedPayment = hasPendingRide || hasPendingCardPayment
            val summary = when {
                hasRidingSession -> "当前有进行中的骑行，请先完成还车和结算后再退出哈啰账号。"
                hasUnconfirmedPayment -> "退出将清除本机订单与支付记录，如已扣款请重新登录后核对。"
                else -> "退出后会清除本机保存的哈啰登录凭据。"
            }
            OverlayDialog(
                show = true,
                title = "确定退出哈啰单车吗？",
                summary = summary,
                onDismissRequest = { showBikeLogoutDialog = false },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { showBikeLogoutDialog = false },
                        modifier = Modifier.weight(1f).pressMotion(scale = 0.96f),
                    )
                    Button(
                        enabled = !hasRidingSession && !bikeState.accountBusy,
                        onClick = {
                            if (bikeModel.removeAccount()) showBikeLogoutDialog = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.error,
                            contentColor = MiuixTheme.colorScheme.onError,
                        ),
                        modifier = Modifier.weight(1f).pressMotion(scale = 0.96f, enabled = !hasRidingSession && !bikeState.accountBusy),
                    ) {
                        Text(if (bikeState.accountBusy) "退出中…" else "退出登录")
                    }
                }
            }
        }

        // 退出确认：只退当前选中的平台，文案里带平台名，避免误以为两个都退
        val target = logoutTarget
        if (target != null) {
            OverlayDialog(
                show = true,
                title = "确定退出${target.label}吗？",
                summary = if (target == Platform.HUI798) {
                    "退出后 798 的设备编号会被清除，需要重新登录；另一个平台的账号不受影响。"
                } else {
                    "只退出胖乖生活，798 的登录状态与数据不受影响。"
                },
                onDismissRequest = { logoutTarget = null }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    TextButton(
                        text = "取消",
                        onClick = { logoutTarget = null },
                        modifier = Modifier.weight(1f).pressMotion(scale = 0.96f)
                    )
                    Button(
                        onClick = {
                            logoutTarget = null
                            onLogout(target)
                        },
                        colors = ButtonDefaults.buttonColors(
                            color = MiuixTheme.colorScheme.error,
                            contentColor = MiuixTheme.colorScheme.onError
                        ),
                        modifier = Modifier.weight(1f).pressMotion(scale = 0.96f)
                    ) {
                        Text("确定")
                    }
                }
            }
        }
    }
}
