package com.life798.mini.core

import java.util.Locale

/**
 * 应用内更新的明确状态机（替代早期只有 updatePreparing 布尔值 + 下载 URL 的组合）。
 *
 * 纯 Kotlin、不依赖 Android，方便 JVM 单测与 Compose 状态订阅。
 */
sealed interface UpdateStage {
    /** 空闲：没有正在进行的下载/安装，若 info 非空则展示「以后再说 / 立即更新」。 */
    data object Idle : UpdateStage

    /** 正在解析当前渠道的正式 APK 下载地址（Gitee 直链，GitHub 镜像探测）。 */
    data object Resolving : UpdateStage

    /** 下载中。totalBytes <= 0 表示 Content-Length 不可靠，界面走不确定进度。 */
    data class Downloading(
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
    ) : UpdateStage

    /** 下载完成，正在校验包名、版本与签名。 */
    data object Verifying : UpdateStage

    /** 需要「安装未知应用」权限；等待用户去设置页授权或手动重试。 */
    data object WaitingInstallPermission : UpdateStage

    /** 安装包已校验通过，等待前台拉起系统安装器。 */
    data object PendingInstall : UpdateStage

    /** 可恢复失败：保留更新弹窗，显示原因与「重试」。 */
    data class Failed(val message: String) : UpdateStage
}

/** 解析 / 下载 / 校验期间禁止关闭弹窗。 */
val UpdateStage.isBusy: Boolean
    get() = this is UpdateStage.Resolving ||
        this is UpdateStage.Downloading ||
        this is UpdateStage.Verifying

val UpdateStage.canDismissDialog: Boolean
    get() = !isBusy

/** 可确定进度返回 0f..1f；总大小未知时返回 null（交给 Miuix 不确定进度动画）。 */
fun updateProgressFraction(downloadedBytes: Long, totalBytes: Long): Float? {
    if (totalBytes <= 0L) return null
    return (downloadedBytes.toDouble() / totalBytes.toDouble()).coerceIn(0.0, 1.0).toFloat()
}

fun formatByteCount(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    if (bytes < 1024L * 1024L) {
        return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    }
    return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
}

fun formatDownloadProgress(downloadedBytes: Long, totalBytes: Long): String {
    return if (totalBytes > 0L) {
        "${formatByteCount(downloadedBytes)} / ${formatByteCount(totalBytes)}"
    } else {
        "已下载 ${formatByteCount(downloadedBytes)}"
    }
}

/** 更新链路面向用户的短提示文案，集中管理避免散落硬编码。 */
object UpdateMessages {
    const val NO_RELEASE_APK = "当前渠道未提供可下载的正式 APK"
    const val RESOLVE_FAILED = "当前渠道暂时无法获取下载地址，请重试"
    const val INSECURE_URL = "下载地址不安全（仅支持 HTTPS）"
    const val HTTP_FAILED = "下载请求失败（服务器返回异常），请重试"
    const val NETWORK_FAILED = "网络异常或连接中断，请重试"
    const val TRUNCATED = "安装包未下载完整，请重试"
    const val DISK_FAILED = "安装包保存失败，请检查存储空间后重试"
    const val VERIFY_FAILED = "安装包校验失败/下载内容异常，请重试"
    const val PERMISSION_HINT = "需要允许本应用「安装未知应用」，才能在应用内安装正式更新包。"
    const val PERMISSION_REQUIRED = "尚未开启安装未知应用权限"
    const val INSTALL_LAUNCH_FAILED = "无法打开系统安装器，请重试"
    const val SETTINGS_LAUNCH_FAILED = "无法打开安装权限设置页，请重试"
}

/**
 * 交给宿主 Activity 执行的一次性外部动作事件。
 *
 * 必须带自增 id 并在消费时按 id 匹配清除，防止重组 / 旋转屏幕重复拉起。
 */
data class UpdateHostEvent(
    val id: Long,
    val type: Type,
    val apkPath: String? = null,
) {
    enum class Type {
        OPEN_INSTALL_SETTINGS,
        LAUNCH_INSTALLER,
    }
}
