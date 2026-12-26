package com.life798.mini.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.runtime.Composable
import com.life798.mini.core.AppLog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Location

/** 打开系统定位服务总开关；个别 ROM 不支持时记录日志并退回系统设置首页。 */
internal fun Context.openSystemLocationSettings() {
    runCatching {
        startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { e ->
        AppLog.w("hellobike-location", "open_location_settings_failed:${e.javaClass.simpleName}")
        runCatching {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

/** 权限缺失弹窗：复用通知/登录说明卡的 InfoCardDialog 样式，关闭后页面仍保留内联重试按钮。 */
@Composable
internal fun LocationPermissionDialog(show: Boolean, onDismiss: () -> Unit, onGrant: () -> Unit) {
    if (!show) return
    InfoCardDialog(
        icon = MiuixIcons.Location,
        title = "开启定位权限",
        subtitle = "用于查询附近骑行卡与车辆位置",
        items = listOf(
            InfoItem("确认所在地区", "查询可购买的校园卡与其他骑行卡"),
            InfoItem("校验骑行位置", "开锁与还车时确认车辆与位置"),
            InfoItem("保护账号安全", "定位仅在本机使用，不改变登录状态"),
        ),
        footnote = "未授权不影响登录与浏览，可随时在页面内重新授权",
        secondaryLabel = "暂不开启",
        primaryLabel = "去授权",
        onSecondary = onDismiss,
        onPrimary = onGrant,
        onDismissRequest = onDismiss,
    )
}

/** 系统定位关闭弹窗：主按钮打开 Settings.ACTION_LOCATION_SOURCE_SETTINGS。 */
@Composable
internal fun LocationDisabledDialog(show: Boolean, onDismiss: () -> Unit, onOpenSettings: () -> Unit) {
    if (!show) return
    InfoCardDialog(
        icon = MiuixIcons.Location,
        title = "打开手机定位",
        subtitle = "系统定位服务已关闭",
        items = listOf(
            InfoItem("确认所在地区", "查询可购买的骑行卡与计费规则"),
            InfoItem("校验骑行位置", "开锁与还车需要确认当前位置"),
            InfoItem("恢复后自动重试", "返回本应用后会自动重新定位"),
        ),
        footnote = "只有打开系统定位后才能确认位置，不影响账号登录",
        secondaryLabel = "暂不开启",
        primaryLabel = "打开系统定位",
        onSecondary = onDismiss,
        onPrimary = onOpenSettings,
        onDismissRequest = onDismiss,
    )
}
