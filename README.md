# 一水通

> 惠生活798 / 胖乖生活 / 哈啰单车 的轻量第三方 Android 客户端：扫码用水、洗衣与骑行，实时查看进度、费用和账单。

[![Release](https://img.shields.io/github/v/release/Foxley-0/YiShuiTong?label=release)](https://github.com/Foxley-0/YiShuiTong/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License](https://img.shields.io/github/license/Foxley-0/YiShuiTong)](LICENSE)

一水通（原名「798 小助手」）是一个只保留高频操作的客户端：登录、扫码、启动、看账单。
没有钱包充值、积分任务、开屏广告和推送 SDK，界面遵循小米 HyperOS / MIUI 风格。

---

## ✨ 功能

- **三平台支持**：惠生活798、胖乖生活与哈啰单车可同时登录，三平台账号、订单与骑行卡分别保存，互不影响。
- **扫码用水**：使用 CameraX + 本地离线二维码引擎，自动识别淋浴设备二维码并启动用水。
- **胖乖洗衣**：支持扫码洗衣、查看洗衣进度与结束提醒。
- **哈啰骑行**：支持扫码或输入 10 位单车码，定位确认车辆与计费后开锁、临时锁车和还车结算；支持哈啰余额、支付宝与银联付款，本机订单可恢复核对。
- **我的骑行卡**：在哈啰单车页顶部条幅查看骑行卡状态与提醒，有效卡扫码后可按官方规则自动开锁，无卡、过期或状态未确认时可手动确认开锁；「我的骑行卡」支持查看卡片状态、有效期与校园学生认证，以及购卡、续费、连续包月签约和支付结果查询。
- **实时进度通知**：淋浴、洗衣进行中通过系统原生通知展示进度并保持后台看护，结束或出账后自动提醒；通知权限提供应用内引导卡片。
- **用量与账单**：从服务端同步账单并生成本地账本，支持按月份滚轮查看统计图表与费用明细，账单可导出与导入备份。
- **常用设备**：记录常用设备与最近流水，常用设备一键直达。
- **外观与动效**：内置多套背景效果，界面组件全部来自 [miuix](https://github.com/YuKongA/miuix)；重做开屏动画并统一按压反馈与页面切换动效。
- **应用内更新**：关于页内置更新检查，可切换 Gitee / GitHub 更新源；直接显示下载进度，支持取消或重试，安装前校验版本与签名，并按引导开启安装权限后拉起系统安装器。

## 📥 下载与安装

- GitHub Releases：[Foxley-0/YiShuiTong](https://github.com/Foxley-0/YiShuiTong/releases)
- Gitee 发行版：[Foxley/YiShuiTong](https://gitee.com/Foxley/YiShuiTong/releases)

从 Gitee 下载时，如果安装包变成 zip 格式，请自行把文件后缀改为 `.apk` 后再安装；如不会操作，可加入 Q 群：1138932680 获取帮助。

- 系统要求：Android 8.0（API 26）及以上
- 首次打开需登录并同意使用须知
- 从旧版本可直接覆盖安装，账号、订单、骑行卡、账单与常用设备保留在本机

## 🔐 权限说明

| 权限 | 用途 |
|---|---|
| 相机 | 扫描设备或单车二维码 |
| 定位 | 哈啰骑行前确认车辆位置与计费 |
| 通知 | 用水 / 洗衣进度与结束、费用提醒 |
| 网络 | 登录、设备控制、骑行与支付、账单同步、检查更新 |
| 前台服务 | 用水 / 洗衣期间保持进度看护 |
| 安装未知应用 | 应用内更新时拉起系统安装器完成 APK 安装 |

应用无广告、无统计、无埋点、无崩溃上报；账户信息和账单只保存在本机。

## 🛠 构建

### 环境要求

- JDK 21
- Android SDK：`compileSdk 37`、`build-tools 35+`
- Gradle 9.5（wrapper 已内置，无需另装）

### 配置参数

API 网关与签名盐值通过 `minimal/secrets.properties` 注入，该文件不进版本控制：

```bash
cd minimal
cp secrets.properties.example secrets.properties
# 编辑 secrets.properties，填入 API_GATEWAY 与 APP_SIGN_SALT
```

缺少该文件仍可编译，但登录会失败。

### 构建命令

```bash
cd minimal
./gradlew :app:assembleDebug      # 产物：app/build/outputs/apk/debug/
./gradlew :app:assembleRelease    # 产物：app/build/outputs/apk/release/
```

### CI

`.github/workflows/minimal.yml` 负责构建与发布：推送 `dev` / `main` 的 `minimal/**` 改动时构建，推送 `v*` 标签时自动创建 GitHub Release、上传正式 APK 并触发 QQ 群播报。

需在仓库 Settings → Secrets 中配置：

| Secret | 用途 |
|---|---|
| `API_GATEWAY` | API 网关，形如 `https://<host>/api/v1` |
| `APP_SIGN_SALT` | 登录签名盐值 |
| `KEYSTORE_BASE64` | 签名 keystore 的 base64 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 密钥别名 |
| `UMENG_PUSH_MESSAGE_SECRET` | 友盟推送密钥（可选） |
| `QQ_APP_ID` / `QQ_CLIENT_SECRET` / `QQ_TARGET_OPENID` | 发版后 QQ 群播报（可选） |

Gitee 代码镜像与发行版在本地同步，发版成功后执行：

```bash
python scripts/sync_to_gitee.py --tag vX.Y.Z --apk 路径/to/一水通-vX.Y.Z-release.apk
```

## 📁 项目结构

```
.
├── minimal/                     主项目：一水通 Android 客户端
│   ├── app/src/main/java/com/life798/mini/
│   │   ├── App.kt               应用入口
│   │   ├── MainActivity.kt      单 Activity 入口
│   │   ├── core/                数据模型、登录态、会话看护、通知、账单同步
│   │   ├── hellobike/           哈啰单车账号、骑行、骑行卡、支付与接口
│   │   ├── net/                 API 客户端、签名、应用内更新下载与校验
│   │   ├── scan/                二维码解析、本地解码引擎
│   │   └── ui/                  Compose 界面与 ViewModel
│   └── app/src/main/res/
├── app/、src/                   历史工程源码，与 minimal 互不影响
├── scripts/                     发版说明校验、Gitee 同步等脚本
└── .github/workflows/           GitHub Actions 构建与发布
```

## 🧰 技术栈

- 语言：Kotlin
- UI：Jetpack Compose + [miuix](https://github.com/YuKongA/miuix)
- 扫码：CameraX + 本地离线二维码引擎（微信二维码 / ZXing 解析）
- 网络与序列化：OkHttp + kotlinx.serialization
- 存储：DataStore
- 支付：支付宝 App 支付、银联手机支付

## ⚠️ 免责声明

- 本项目为非官方第三方客户端，与惠生活798、胖乖生活、哈啰单车及其服务提供方无关。
- 请仅使用你本人有权访问的账户和设备，并遵守相关服务规则。
- 项目按现状提供，不对可用性、准确性作任何保证，使用风险由使用者自行承担。

## 📄 许可证与致谢

- 许可证：[MIT](LICENSE)
- UI 组件：[YuKongA/miuix](https://github.com/YuKongA/miuix)
