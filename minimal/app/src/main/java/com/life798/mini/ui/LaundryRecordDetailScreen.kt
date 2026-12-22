package com.life798.mini.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.core.AppLog
import com.life798.mini.core.laundry.LaundryPhase
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.laundry.MerchantContact
import com.life798.mini.core.laundry.washerDisplayName
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.icon.extended.Copy
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.icon.extended.Phone
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 洗衣记录详情（只读回执档案）。
 *
 * - 只接收 sessionId，由调用方从本地 [LaundrySession] 列表按 id 查找；
 * - **不**复用 [PangguaiWashingScreen]，不调 `openWashing`，不请求 `/order/detail`；
 * - 纯只读回执：不提供任何计时、进度、刷新或状态变更操作；
 * - 商家联系方式只读已持久化的 `session.contacts`，没有则如实说明，不补默认客服。
 */
@Composable
fun LaundryRecordDetailScreen(
    session: LaundrySession?,
    onBack: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        SmallTopAppBar(
            title = "记录详情",
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = MiuixIcons.Back,
                        contentDescription = "返回洗衣记录",
                        tint = cs.onSurface,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        )

        if (session == null) {
            RecordMissing(onBack = onBack)
        } else {
            RecordArchive(session = session)
        }
    }
}

@Composable
private fun RecordMissing(onBack: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "记录不存在或已过期",
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "该洗衣记录可能已超过保留期限，请返回列表查看其他记录。",
                fontSize = 13.sp,
                color = cs.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("返回记录列表", fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun RecordArchive(session: LaundrySession) {
    val cs = MiuixTheme.colorScheme
    val ended = session.phase == LaundryPhase.Ended
    val closed = session.phase == LaundryPhase.Closed
    var showContacts by remember(session.sessionId) { mutableStateOf(false) }

    ContactSheet(
        show = showContacts,
        contacts = session.contacts,
        onClose = { showContacts = false },
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(8.dp))

        // 结果头：已完成 / 已关闭
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (ended) MiuixIcons.Basic.Check else MiuixIcons.Close,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (ended) "已完成" else "已关闭",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when {
                            ended -> "洗衣已完成"
                            closed -> "订单已关闭，未完成洗衣"
                            else -> "订单已结束"
                        },
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariantSummary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 回执明细
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                RecordOrderRow(session.orderNo)
                RecordInfoRow("门店", session.shopName.ifBlank { "未记录" })
                RecordInfoRow("设备", washerDisplayName(session.deviceName))
                RecordInfoRow("洗衣程序", session.skuName.ifBlank { "未记录" })
                RecordInfoRow(
                    "程序时长",
                    if (session.minutes > 0) "约 ${session.minutes} 分钟" else "未记录",
                )
                RecordInfoRow(
                    "费用",
                    if (session.price.isNotBlank()) "¥${session.price}" else "未记录",
                )
                RecordInfoRow(
                    "下单手机号",
                    if (session.orderPhone.isNotBlank()) {
                        AppLog.maskPhone(session.orderPhone)
                    } else {
                        "未记录"
                    },
                )
                RecordInfoRow(
                    "下单时间",
                    formatTime(session.createdAtMillis ?: session.startedAtMillis),
                )
                RecordInfoRow("开始时间", formatTime(session.startedAtMillis))
                session.expectedEndMillis?.let {
                    RecordInfoRow("预计结束", formatTime(it))
                }
                session.finishedAtMillis?.let {
                    RecordInfoRow("实际完成", formatTime(it))
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 售后入口：只读本地持久化的 contacts；无联系方式时不伪造、不可点击
        OrderHelpCard(
            onContact = if (session.contacts.isNotEmpty()) {
                { showContacts = true }
            } else {
                null
            },
        )

        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun RecordOrderRow(orderNo: String) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    var copied by remember(orderNo) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_400)
            copied = false
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("订单号", fontSize = 13.sp, color = cs.onSurfaceVariantSummary)
        Text(
            text = orderNo.ifBlank { "未记录" },
            fontSize = 14.sp,
            color = cs.onSurface,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (orderNo.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = "复制订单号") {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                            ?: return@clickable
                        clipboard.setPrimaryClip(ClipData.newPlainText("订单号", orderNo))
                        copied = true
                        if (Build.VERSION.SDK_INT < 33) {
                            Toast.makeText(context, "订单号已复制", Toast.LENGTH_SHORT).show()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Crossfade(copied, animationSpec = tween(140), label = "recordOrderCopy") { done ->
                    val background = if (done) {
                        cs.primary.copy(alpha = 0.12f)
                    } else {
                        cs.onSurface.copy(alpha = 0.055f)
                    }
                    Icon(
                        imageVector = if (done) MiuixIcons.Basic.Check else MiuixIcons.Copy,
                        contentDescription = if (done) "已复制" else "复制订单号",
                        tint = if (done) cs.primary else cs.onSurfaceVariantSummary,
                        modifier = Modifier
                            .size(30.dp)
                            .background(background, RoundedCornerShape(9.dp))
                            .padding(6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordInfoRow(label: String, value: String) {
    val cs = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = cs.onSurfaceVariantSummary,
            modifier = Modifier.width(88.dp),
        )
        Text(
            text = value,
            fontSize = 14.sp,
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ContactSheet(
    show: Boolean,
    contacts: List<MerchantContact>,
    onClose: () -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val context = LocalContext.current
    OverlayBottomSheet(
        show = show,
        title = "联系商家",
        backgroundColor = cs.surfaceContainer,
        renderInRootScaffold = true,
        endAction = {
            IconButton(onClick = onClose) {
                Icon(MiuixIcons.Close, contentDescription = "关闭", tint = cs.onSurface)
            }
        },
        onDismissRequest = onClose,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            if (contacts.isEmpty()) {
                Text("暂未保存商家联系方式", color = cs.onSurfaceVariantSummary)
                return@Column
            }
            contacts.forEach { contact ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClickLabel = "打开拨号盘") {
                            val intent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", contact.phone, null))
                            runCatching { context.startActivity(intent) }
                                .onSuccess { onClose() }
                                .onFailure {
                                    Toast.makeText(context, "无法打开拨号盘，请手动拨号", Toast.LENGTH_SHORT).show()
                                }
                        }
                        .heightIn(min = 56.dp)
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = contact.label.ifBlank { "商家电话" },
                            fontSize = 13.sp,
                            color = cs.onSurfaceVariantSummary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = contact.phone,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (contact.description.isNotBlank()) {
                            Text(
                                text = contact.description,
                                fontSize = 13.sp,
                                color = cs.onSurfaceVariantSummary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = MiuixIcons.Phone,
                        contentDescription = "拨号",
                        tint = cs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private fun formatTime(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(millis))
