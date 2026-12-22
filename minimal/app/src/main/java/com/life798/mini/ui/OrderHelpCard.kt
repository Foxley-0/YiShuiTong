package com.life798.mini.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronForward
import top.yukonga.miuix.kmp.icon.extended.Phone
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 售后入口卡片：洗衣状态页与洗衣记录详情页共用同一实现，样式不允许各写一套。
 *
 * - [onContact] 非空：整张卡可点（无障碍标签「联系商家」），标题行右侧显示
 *   「联系商家 + 箭头」；说明文字在标题行下方占满整列宽度，不被右侧文字挤压。
 * - [onContact] 为空：保留同一张卡的外壳、Phone 图标、标题和内边距，整卡不可点击，
 *   隐藏右侧「联系商家」与箭头，说明改为如实告知未保存联系方式。
 *
 * 说明文案只描述入口用途：联系渠道与号码完全由调用方从本地已持久化的
 * `session.contacts` 提供，这里不伪造联系方式、不补默认客服。
 */
@Composable
internal fun OrderHelpCard(
    onContact: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cs = MiuixTheme.colorScheme
    val hasContact = onContact != null
    val clickModifier = if (onContact != null) {
        Modifier.clickable(onClickLabel = "联系商家", onClick = onContact)
    } else {
        Modifier
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(clickModifier),
        colors = CardDefaults.defaultColors(color = cs.surfaceContainer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = MiuixIcons.Phone,
                contentDescription = null,
                tint = cs.primary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "订单有问题？",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (hasContact) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "联系商家",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
                            maxLines = 1,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = MiuixIcons.ChevronForward,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (hasContact) {
                        "如设备故障、扣费异常或订单未正常结束，可联系商家处理。"
                    } else {
                        "暂未保存商家联系方式，请通过下单平台或现场公示电话咨询。"
                    },
                    fontSize = 12.sp,
                    color = cs.onSurfaceVariantSummary,
                    lineHeight = 18.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
