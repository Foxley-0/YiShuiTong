# 一水通

> 慧生活798 / 胖乖生活 的轻量第三方 Android 客户端：扫码启动用水设备，实时查看进度、费用与账单。

[![Release](https://img.shields.io/github/v/release/Foxley-0/YiShuiTong?label=release)](https://github.com/Foxley-0/YiShuiTong/releases)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![License](https://img.shields.io/github/license/Foxley-0/YiShuiTong)](LICENSE)

一水通（原名「798 小助手」）是一个只保留高频操作的客户端：登录、扫码、启动、看账单。
没有钱包充值、积分任务、开屏广告和推送 SDK，界面遵循小米 HyperOS / MIUI 风格。

---

## ✨ 功能

- **双平台支持**：惠生活798 与胖乖生活可同时登录，账号状态、账单、常用设备按平台隔离，互不影响。
- **扫码启动**：使用 CameraX + ZXing 本地解码，自动识别设备二维码并启动用水设备。
- **胖乖洗衣**：支持扫码洗衣、查看洗衣进度与结束提醒。
- **实时进度通知**：淋浴、洗衣进行中通过系统原生通知展示进度，结束或出账后自动提醒；通知权限提供应用内引导卡片。
- **用量与账单**：从服务端同步账单，生成本地账本，支持按月统计图表、费用明细，账单可导出与导入备份。
- **常用设备**：记录常用设备与最近流水，常用设备一键直达。
- **外观设置**：内置多套背景效果，界面组件全部来自 [miuix](https://github.com/YuKongA/miuix)。
- **检查更新**：关于页内置检查更新，自动读取 Release 说明；APK 下载优先直连，失败时自动切换加速镜像。

## 📥 下载与安装

前往 [Releases](https://github.com/Foxley-0/YiShuiTong/releases) 下载最新 APK 安装。

- 系统要求：Android 8.0（API 26）及以上
- 首次打开需登录并同意使用须知
- 从旧版本可直接覆盖安装，账号、账单、常用设备保留在本机

## 🔐 权限说明

| 权限 | 用途 |
|---|---|
| 相机 | 扫描设备二维码 |
| 通知 | 用水 / 洗衣进度与结束、费用提醒 |
| 网络 | 登录、设备控制、账单同步、检查更新 |
| 前台服务 | 用水 / 洗衣期间保持进度看护 |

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

`.github/workflows/minimal.yml` 负责构建与发布：推送 `dev` / `main` 的 `minimal/**` 改动时构建，推送 `v*` 标签时自动创建 Release 并上传 APK。

需在仓库 Settings → Secrets 中配置：

| Secret | 用途 |
|---|---|
| `API_GATEWAY` | API 网关，形如 `https://<host>/api/v1` |
| `APP_SIGN_SALT` | 登录签名盐值 |
| `KEYSTORE_BASE64` | 签名 keystore 的 base64 |
| `KEYSTORE_PASSWORD` | keystore 密码 |
| `KEY_ALIAS` | 密钥别名 |

## 📁 项目结构

```
.
├── minimal/                     主项目：一水通 Android 客户端
│   ├── app/src/main/java/com/life798/mini/
│   │   ├── App.kt               应用入口
│   │   ├── MainActivity.kt      单 Activity 入口
│   │   ├── core/                数据模型、登录态、会话看护、通知、账单同步
│   │   ├── net/                 API 客户端、签名、更新检查与镜像
│   │   ├── scan/                二维码解析、ZXing 解码
│   │   └── ui/                  Compose 界面与 ViewModel
│   └── app/src/main/res/
├── app/、src/                   上游 WaterWidget 遗留源码，与 minimal 互不影响
├── scripts/                     发版说明校验等脚本
└── .github/workflows/           GitHub Actions 构建与发布
```

## 🧰 技术栈

- 语言：Kotlin
- UI：Jetpack Compose + [miuix](https://github.com/YuKongA/miuix)
- 扫码：CameraX + ZXing
- 网络：OkHttp
- 存储：DataStore

## ⚠️ 免责声明

- 本项目为非官方第三方客户端，与慧生活798、胖乖生活及其服务提供方无关。
- 请仅使用你本人有权访问的账户和设备，并遵守相关服务规则。
- 项目按现状提供，不对可用性、准确性作任何保证，使用风险由使用者自行承担。

## 📄 许可证与致谢

- 许可证：[MIT](LICENSE)
- 上游：[nocookies111/life-798](https://github.com/nocookies111/life-798)
- UI 组件：[YuKongA/miuix](https://github.com/YuKongA/miuix)
