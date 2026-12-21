package com.life798.mini.ui

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.life798.mini.R

/**
 * 「一水通」标题艺术字：霞鹜漫黑（LXGW Marker Gothic）只保留三个字的子集，1.8 KB。
 *
 * 关于页与启动页共用同一个 FontFamily 实例；字体自带笔重，不再额外叠加 fontWeight。
 */
internal val YstTitleFont: FontFamily = FontFamily(Font(R.font.yst_marker))
