package com.life798.mini.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.life798.mini.core.AppLog
import com.life798.mini.core.laundry.LaundryPhase
import com.life798.mini.core.laundry.LaundrySession
import com.life798.mini.core.laundry.LaundryUiLogic
import com.life798.mini.core.laundry.washerDisplayName
import com.life798.mini.ui.devicecard.DeviceIcons
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Phone
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 洗衣记录页。
 *
 * 只收终态订单（已完成含未取衣 / 已关闭），按开始时间倒序；进行中的会话不进这里。
 * 点任意一单进入只读回执详情 [LaundryRecordDetailScreen]，只传 sessionId，不重新请求服务端。
 */
@Composable
fun LaundryHistoryScreen(
    sessions: List<LaundrySession>,
    onBack: () -> Unit,
    onOpen: (LaundrySession) -> Unit,
) {
    val cs = MiuixTheme.colorScheme
    val sorted = remember(sessions) { LaundryUiLogic.historyRecords(sessions) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
    ) {
        SmallTopAppBar(
            title = "洗衣记录",
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = MiuixIcons.Back,
                        contentDescription = "返回",
                        tint = cs.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        )

        if (sorted.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "暂无洗衣记录",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "完成洗衣后，订单号和商家联系方式会保存在这里。",
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariantSummary
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "hint") {
                    HistoryHint()
                }
                items(sorted, key = { it.sessionId }) { session ->
                    LaundryHistoryCard(session = session, onClick = { onOpen(session) })
                }
            }
        }
    }
}

@Composable
private fun HistoryHint() {
    val cs = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = MiuixIcons.Phone,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "点开订单可复制订单号；订单有问题可联系商家。",
            fontSize = 12.sp,
            color = cs.onSurfaceVariantSummary
        )
    }
}

@Composable
private fun LaundryHistoryCard(session: LaundrySession, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val statusColor = when (session.phase) {
        LaundryPhase.Ended -> cs.primary
        LaundryPhase.Closed -> cs.onSurfaceVariantSummary
        else -> cs.primary
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(cs.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = DeviceIcons.Washer,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = washerDisplayName(session.deviceName),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = historyStatus(session),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusColor,
                        maxLines = 1
                    )
                }
                val sub = listOf(session.skuName, session.shopName)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = sub,
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    text = "订单号 ${session.orderNo.ifBlank { "暂无" }}",
                    fontSize = 13.sp,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "下单手机号 ${AppLog.maskPhone(session.orderPhone).ifBlank { "未记录" }}",
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = historyTimeLine(session),
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                imageVector = MiuixIcons.ChevronForward,
                contentDescription = null,
                tint = cs.onSurfaceVariantSummary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

private fun historyStatus(s: LaundrySession): String = LaundryUiLogic.recordStatusLabel(s)

private fun historyTimeLine(s: LaundrySession): String {
    val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
    val time = when (s.phase) {
        LaundryPhase.Ended -> (s.finishedAtMillis ?: s.expectedEndMillis ?: s.startedAtMillis)
            .let { "完成 ${fmt.format(Date(it))}" }

        LaundryPhase.Closed -> "开始 ${fmt.format(Date(s.startedAtMillis))}"
        else -> "开始 ${fmt.format(Date(s.startedAtMillis))}"
    }
    val price = s.price.takeIf { it.isNotBlank() && it != "0.00" }?.let { " · ¥$it" }.orEmpty()
    return time + price
}
