package com.life798.mini.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.core.AppLog
import com.life798.mini.core.DevicePrefs
import com.life798.mini.core.Platform
import com.life798.mini.core.UiPrefs
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.water.PangguaiWaterStore
import com.life798.mini.scan.WxQrEngine
import com.life798.mini.ui.devicecard.DeviceCardItem
import com.life798.mini.ui.devicecard.DeviceIcons
import com.life798.mini.ui.devicecard.DeviceKind
import com.life798.mini.ui.devicecard.DeviceSource
import com.life798.mini.ui.water.PgWaterState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 扫码成功后要去哪一类页面。
 *
 * 由 `onDecoded` 在解析这次二维码时直接给出，`onScanned` 只按它跳转，
 * 不再回头读各 ViewModel 的残留状态猜路由（那是「扫 798 却进胖乖用水」的根因）。
 */
enum class ScanTarget {
    /** 慧生活798：按是否有同设备会话进 START / USING。 */
    HUI798,

    /** 胖乖洗衣机（NQT）。 */
    PANGGUAI_WASHER,

    /** 胖乖饮水机 / 淋浴（SN）。 */
    PANGGUAI_WATER,
}

/**
 * 扫描 tab 首页：入口卡、待取衣横幅、常用设备、洗衣记录入口。
 *
 * 相机和识别**不在这里**：点「开始扫描」由 MainActivity push 全屏二级路由 SCAN_CAPTURE，
 * 进入 [ScanCaptureScreen] 后才申请权限并自动开相机；首页只负责预热模型和展示。
 */
@Composable
fun ScanScreen(
    state: UiState,
    onEnter: () -> Unit,
    onStartScan: () -> Unit,
    /** 胖乖饮水 / 淋浴的运行态，「正在使用」要看它 */
    pgWater: PgWaterState? = null,
    /** 胖乖洗衣的运行态，允许同时多台 */
    pgLaundry: List<LaundrySession> = emptyList(),
    /** 点任意一张设备卡：去哪一页由调用方按平台 + 类型决定 */
    onOpenDevice: (DeviceCardItem) -> Unit = {},
    /** 点待取件横幅：进洗衣状态页（多台时是最近完成的那台） */
    onOpenPickup: (LaundrySession) -> Unit = {},
    /** 点「已取衣 / 全部标记已取衣」：只清首页提醒，记录保留在「洗衣记录」里 */
    onDismissPickup: () -> Unit = {},
    /** 打开「洗衣记录」：终态订单可查看只读回执 */
    onOpenLaundryHistory: () -> Unit = {},
    /** 底栏占掉的高度。设备列表底部要避开它，否则最后一项会被胶囊压住 */
    bottomInset: Dp = 0.dp,
    /** 点重要提示条上的「去登录」：由调用方决定去添加账号页还是先切平台 */
    onFixAccount: (Platform) -> Unit = {},
) {
    val context = LocalContext.current

    // 两个平台各一个仓库，key 还是老规矩（`favorites_<798手机号>` / `pangguai-favorites_<胖乖手机号>`），
    // 存储格式一个字节都没改。读的时候由 DeviceSource 合并成一个列表，界面上不分平台。
    val huiPrefs = remember(state.activeOwnerKey) {
        DevicePrefs(context, state.phone, Platform.HUI798)
    }
    val pgOwner = state.account(Platform.PANGGUAI).phone
    val pgPrefs = remember(pgOwner) {
        DevicePrefs(context, pgOwner, Platform.PANGGUAI)
    }
    // 胖乖设备的真实分类（04 饮水 / 08 淋浴）只有这张表里有：扫码时服务端返回、随设备一起存下。
    // 流水里没存类型，所以读列表时按编号回来查，不新增字段、不改格式。
    val pgWaterStore = remember { PangguaiWaterStore(context) }
    var deviceTick by remember { mutableStateOf(0) }
    val source = remember(huiPrefs, pgPrefs, deviceTick) {
        // 当前列表共用一份分类快照，避免每张卡都重新解析整张设备表。
        val devices by lazy { pgWaterStore.devices() }
        DeviceSource(huiPrefs, pgPrefs) { id, name ->
            devices.firstOrNull {
                it.sn == id || it.deviceId == id || it.imei == id ||
                    (name.isNotBlank() && it.name == name)
            }?.categoryCode
        }
    }

    /** 某个条目属于哪个仓库 —— 改完要写回它自己的 key。 */
    fun prefsOf(item: DeviceCardItem): DevicePrefs =
        if (item.platform == Platform.PANGGUAI) pgPrefs else huiPrefs

    var showRecent by remember { mutableStateOf(false) }
    val favorites = remember(source) { source.favorites() }
    val recent = remember(source, showRecent) {
        if (showRecent) source.recent() else emptyList()
    }

    /**
     * 卡片里要展示的设备：三个来源并列 —— 798 会话、胖乖水、胖乖洗衣。
     */
    val activeDevices = remember(source, state.session, pgWater, pgLaundry) {
        source.active(state.session, pgWater, pgLaundry)
    }

    // 洗完了要取衣：它是一件待办，不是「正在使用的设备」，所以独立成一条横幅。
    val pickup = pendingPickup(pgLaundry)

    val prefs = remember { UiPrefs(context) }
    val notifyEnabled = rememberNotificationsEnabled()
    var notifyBannerDismissed by remember { mutableStateOf(prefs.notifyBannerDismissed) }
    var showNotifyDialog by remember { mutableStateOf(false) }
    var showNotifyDismissedDialog by remember { mutableStateOf(false) }
    val showNotifyBanner = !notifyEnabled && !notifyBannerDismissed

    var loginDismissed by remember {
        mutableStateOf(Platform.entries.filter { prefs.loginNoticeDismissed(it) }.toSet())
    }
    var loginDialogPlatform by remember { mutableStateOf<Platform?>(null) }

    var renaming by remember { mutableStateOf<DeviceCardItem?>(null) }

    /** 管理模式：只影响下面那几张设备卡，不接管整页、不隐藏底栏。 */
    var managing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }

    // 冷启动与联网校验并行预热；首次进入首页/登录后在这里补上。
    LaunchedEffect(Unit) {
        AppLog.i("Scan", "扫码首页就绪，模型已预热=${WxQrEngine.isReady()}")
        val ok = WxQrEngine.isReady() || withContext(Dispatchers.IO) { WxQrEngine.init(context) }
        if (!ok) {
            Toast.makeText(
                context,
                "扫码引擎加载失败：${WxQrEngine.status()}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    LaunchedEffect(Unit) { onEnter() }

    Box(modifier = Modifier.fillMaxSize()) {
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.background)
                .padding(top = statusTop)
        ) {
            PageTop()

            // 重要情况提示条：凭证失效、未登录这类会让主流程失效的状态，
            // 统一由 NoticeCenter 从账号状态派生，这里只负责摆位置。
            val notices = buildNotices(
                state = state,
                onFix = onFixAccount,
                isLoginDismissed = { it in loginDismissed },
                onLoginClick = { loginDialogPlatform = it },
            )
            if (notices.isNotEmpty() || showNotifyBanner) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NoticeStack(notices = notices)
                    if (showNotifyBanner) {
                        NotifyPermissionBanner(onClick = { showNotifyDialog = true })
                    }
                }
            }

            // 页头到卡片 52dp：这段留白是整页的呼吸区；有提示条时收到 14dp。
            Spacer(Modifier.height(if (notices.isEmpty() && !showNotifyBanner) 52.dp else 14.dp))

            HeroCard(
                devices = activeDevices,
                enabled = !managing,
                onStartScan = onStartScan,
                onOpenRecent = { showRecent = true },
                onOpenDevice = onOpenDevice
            )

            if (pickup.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                PickupBanner(
                    sessions = pickup,
                    onOpen = onOpenPickup,
                    onDismissAll = onDismissPickup,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            DeviceSection(
                favorites = favorites,
                activeKeys = activeDevices
                    .filter { it.kind != DeviceKind.WASHER_DONE }
                    .map { it.key }
                    .toSet(),
                managing = managing,
                selected = selected,
                onPick = onOpenDevice,
                onToggleSelect = { key ->
                    selected = if (key in selected) selected - key else selected + key
                },
                onSelectAll = {
                    selected = if (selected.size == favorites.size) {
                        emptySet()
                    } else {
                        favorites.map { it.key }.toSet()
                    }
                },
                onToggleManage = {
                    managing = !managing
                    if (!managing) selected = emptySet()
                },
                onRename = { item -> renaming = item },
                onRemove = {
                    val byKey = favorites.associateBy { it.key }
                    val count = selected.size
                    selected.forEach { key ->
                        byKey[key]?.let { prefsOf(it).removeFavorite(it.deviceId) }
                    }
                    selected = emptySet()
                    deviceTick++
                    Toast.makeText(context, "已移出 $count 台设备", Toast.LENGTH_SHORT).show()
                },
                onOpenLaundryHistory = onOpenLaundryHistory,
                bottomInset = bottomInset,
                modifier = Modifier.weight(1f)
            )
        }
    }

    // 最近 7 天抽屉
    @Suppress("DEPRECATION")
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val sheetListHeight = (screenHeight * 0.50f - 52.dp).coerceAtLeast(150.dp)

    OverlayBottomSheet(
        show = showRecent,
        title = "最近 7 天",
        backgroundColor = MiuixTheme.colorScheme.surfaceContainer,
        endAction = {
            IconButton(onClick = { showRecent = false }) {
                Icon(
                    imageVector = MiuixIcons.Close,
                    contentDescription = "关闭",
                    tint = MiuixTheme.colorScheme.onBackground
                )
            }
        },
        cornerRadius = 26.dp,
        onDismissRequest = { showRecent = false }
    ) {
        RecentSheetContent(
            recent = recent,
            favoriteKeys = favorites.map { it.key }.toSet(),
            listHeight = sheetListHeight,
            onPick = { item ->
                showRecent = false
                onOpenDevice(item)
            },
            onAdd = { item ->
                prefsOf(item).addFavorite(item.deviceId)
                deviceTick++
                Toast.makeText(context, "已添加到常用设备", Toast.LENGTH_SHORT).show()
            }
        )
    }

    // 通知权限说明卡片
    if (showNotifyDialog) {
        NotifyPermissionDialog(
            secondaryLabel = "永不提醒",
            onSecondary = {
                prefs.notifyBannerDismissed = true
                notifyBannerDismissed = true
                showNotifyDialog = false
                showNotifyDismissedDialog = true
            },
            onOpenSettings = {
                showNotifyDialog = false
                openNotificationSettings(context)
            },
            onDismissRequest = { showNotifyDialog = false },
        )
    }

    if (showNotifyDismissedDialog) {
        OverlayDialog(
            show = true,
            title = "已关闭提醒",
            summary = "之后可随时在「设置 - 通知权限」中重新开启。",
            onDismissRequest = { showNotifyDismissedDialog = false }
        ) {
            TextButton(
                text = "知道了",
                onClick = { showNotifyDismissedDialog = false },
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // 未登录提示说明卡片
    loginDialogPlatform?.let { platform ->
        LoginRequiredDialog(
            platform = platform,
            onLogin = {
                loginDialogPlatform = null
                onFixAccount(platform)
            },
            onNeverRemind = {
                prefs.setLoginNoticeDismissed(platform, true)
                loginDismissed = loginDismissed + platform
                loginDialogPlatform = null
            },
            onDismissRequest = { loginDialogPlatform = null },
        )
    }

    // 改名弹窗
    renaming?.let { item ->
        val entry = prefsOf(item).favorites().firstOrNull { it.id == item.deviceId }
        RenameDialog(
            initialAlias = entry?.alias.orEmpty(),
            summary = entry?.name,
            onConfirm = { alias ->
                prefsOf(item).renameFavorite(item.deviceId, alias)
                deviceTick++
                renaming = null
            },
            onDismiss = { renaming = null }
        )
    }
}

/**
 * 扫描页顶部的黄色通知权限条幅。
 */
@Composable
private fun NotifyPermissionBanner(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isSystemInDarkTheme()
    val container = if (dark) Color(0xFF3A2E12) else Color(0xFFFFF1CC)
    val content = if (dark) Color(0xFFFFE7B3) else Color(0xFF4A3A00)
    val accent = if (dark) Color(0xFFFFC857) else Color(0xFFD97706)

    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp),
        shape = RoundedCornerShape(10.dp),
        color = container,
        contentColor = content,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = DeviceIcons.Warning,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = accent,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "未开启通知权限，提醒无法显示",
                color = content,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "去开启",
                color = accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                modifier = Modifier.size(11.dp),
                tint = accent,
            )
        }
    }
}

/**
 * 改名弹窗。
 */
@Composable
private fun RenameDialog(
    initialAlias: String,
    summary: String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(initialAlias, summary) { mutableStateOf(initialAlias) }

    OverlayDialog(
        show = true,
        title = "重命名",
        summary = summary?.ifBlank { null },
        onDismissRequest = onDismiss
    ) {
        TextField(
            value = text,
            onValueChange = { if (it.length <= 16) text = it },
            label = "设备名字",
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(20.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TextButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { onConfirm(text) },
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.weight(1f)
            ) {
                Text("保存")
            }
        }
    }
}
