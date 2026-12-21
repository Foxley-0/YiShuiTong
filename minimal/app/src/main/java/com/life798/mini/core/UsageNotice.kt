package com.life798.mini.core

import java.security.MessageDigest

/**
 * 《使用须知与隐私说明》正文。
 *
 * 故意做成纯数据、不碰 Android —— [hash] 要在没有 Context 的地方也能算出来，
 * [UsageConsent] 靠它判断「这份文案用户到底同意过没有」。
 */
object UsageNotice {

    const val TITLE = "使用须知与隐私说明"

    /**
     * 一条正文。
     *
     * @param heading 小标题
     * @param body 正文
     * @param emphasis 需要加粗的词。命不中就按普通文字渲染，不会报错；
     *   加粗只加字重不加颜色，暗色下也不会因为写死颜色而看不清
     */
    data class Clause(
        val heading: String,
        val body: String,
        val emphasis: List<String> = emptyList(),
    )

    val CLAUSES: List<Clause> = listOf(
        Clause(
            heading = "项目性质",
            body = "更新日期：2026 年 12 月 21 日\n" +
                "欢迎使用一水通（以下简称“本应用”）。本应用是非官方开源项目，与「798 惠生活」「胖乖生活」" +
                "运营方无隶属、合作或授权关系。请在使用前阅读本须知，勾选同意或继续使用即表示你已理解并接受以下内容。",
            emphasis = listOf("非官方开源项目", "无隶属、合作或授权关系"),
        ),
        Clause(
            heading = "信息收集与使用",
            body = "本应用不收集、不上传敏感隐私数据至开发者服务器，也不向友盟等第三方提供你的账号和业务数据。\n" +
                "1. 本地数据（仅保存在本机）：登录凭证、手机号、账单、常用设备、洗衣记录、设置等仅保存在本机应用私有目录，" +
                "用于登录、设备控制和记录展示。手机号和登录凭证仅用于向服务方官方接口发起请求，不会上传给开发者或友盟，卸载应用即删除。\n" +
                "2. 统计分析：接入友盟移动统计 SDK，收集设备标识（Android ID、OAID、GUID）、" +
                "设备信息（型号、系统版本、屏幕、语言、时区）、网络信息（IP、网络类型、运营商）及应用使用数据，用于了解应用运行情况。\n" +
                "3. 性能监控：接入友盟应用性能监控 SDK，收集设备信息、应用信息及崩溃、启动、页面、网络等性能数据，用于排查崩溃和卡顿。\n" +
                "4. 消息推送：接入友盟消息推送 SDK，收集设备标识、设备与网络信息及推送送达、点击记录，用于接收通知消息。\n" +
                "上述 SDK 仅采集设备与使用信息，不会获取你的手机号、订单号、登录凭证、账单和常用设备。",
            emphasis = listOf(
                "不收集、不上传敏感隐私数据至开发者服务器",
                "仅保存在本机",
                "不会上传给开发者或友盟",
                "不会获取你的手机号、订单号、登录凭证、账单和常用设备",
            ),
        ),
        Clause(
            heading = "权限说明",
            body = "本应用仅申请实现功能所必需的权限：\n" +
                "· 相机：扫描设备二维码；\n" +
                "· 通知：显示用水、洗衣进度及结束提醒；\n" +
                "· 网络：登录、设备控制、账单同步及更新检查；\n" +
                "· 前台服务与唤醒锁：仅在用水、淋浴或洗衣进行期间保持看护和计时刷新。\n" +
                "本应用不申请定位、通讯录、短信、电话状态等权限。",
            emphasis = listOf("仅申请实现功能所必需的权限", "不申请定位、通讯录、短信、电话状态等权限"),
        ),
        Clause(
            heading = "第三方 SDK",
            body = "本应用接入由友盟同欣（北京）科技有限公司提供的以下 SDK：\n" +
                "· 友盟移动统计 SDK：用于应用统计分析；\n" +
                "· 友盟应用性能监控 SDK：用于崩溃与性能监控；\n" +
                "· 友盟消息推送 SDK：用于消息推送。\n" +
                "友盟隐私政策：https://www.umeng.com/page/policy\n" +
                "除上述 SDK 及完成业务所必需的官方接口外，本应用不会向其他第三方共享你的信息。",
            emphasis = listOf("友盟同欣（北京）科技有限公司"),
        ),
        Clause(
            heading = "信息存储与保护",
            body = "本机数据保存在应用私有目录，卸载应用会一并删除且不可恢复。" +
                "第三方 SDK 上报的数据按其隐私政策存储和处理。我们采取合理的技术措施保护数据安全。",
        ),
        Clause(
            heading = "你的权利",
            body = "你可以在应用内清除记录、退出登录或卸载应用来删除本地数据；可以通过系统设置关闭通知权限；" +
                "如不同意本须知，可停止使用本应用。涉及第三方 SDK 已上报数据的查询或删除，可通过友盟隐私政策中的渠道处理。",
        ),
        Clause(
            heading = "未成年人保护",
            body = "未成年人应在监护人同意和指导下使用本应用。",
        ),
        Clause(
            heading = "政策更新与联系",
            body = "本须知更新后会在应用内提示，重大变更将重新征得你的同意。" +
                "如有问题，可通过项目仓库提交反馈：https://github.com/Foxley-0/YiShuiTong/issues",
        ),
    )

    /** 结尾那条不编号的提醒。 */
    const val FOOTER = "若不同意以上内容，请不要登录使用。"

    /**
     * 全文指纹（SHA-256 前 8 字节）。
     *
     * 改一个字这里就变，之前存下的同意记录随之失效，用户会被要求重读一遍 ——
     * 这是这套机制唯一的意义：不让人在不知情的情况下被旧同意书覆盖。
     */
    val hash: String by lazy {
        val raw = buildString {
            append(TITLE).append('\u0001')
            CLAUSES.forEach {
                append(it.heading).append('\u0002').append(it.body).append('\u0001')
            }
            append(FOOTER)
        }
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
