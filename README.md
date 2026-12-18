# GitPocket

轻量、直连、无广告的安卓端 GitHub 浏览器。约 1.5 MB，原生 Java + 手写自绘控件，支持 Android 8.0（API 26）及以上。

> 不仅是一个 GitHub 网页壳，也内置一层**仅接管 DNS 的 DoH 加密解析**，用来避开常见的 DNS 污染；网页与下载流量不会被代理。

## 功能

- **一键直连加速**：Android `VpnService` 仅拦截 DNS 请求，通过 HTTPS（DoH）向阿里 DNS / DNSPod / Cloudflare / Google 解析，支持固定 IP 引导，避免 DNS 污染导致 GitHub 打不开。
- **轻量 GitHub 启动台**：搜索仓库 / 用户 / Issue，快捷进入 Trending、Explore、Star、Issue、PR、通知；最近访问自动记录。
- **内置多标签浏览器**：最多 8 个标签并自动恢复；前进 / 后退、刷新、桌面版 UA、收藏、历史、分享、外部浏览器打开、深色网页适配、文件上传、新窗口 / 弹窗支持。
- **下载加速网关（可选，默认关闭）**：将 Release、Raw、Archive 文件经用户可配置的下载网关下载，网页与登录仍保持直连；内置下载记录与重试。
- **网络体检**：一键并行检测系统 DNS、加密 DNS、GitHub HTTPS 与 raw.githubusercontent.com 连通性。
- **记录与隐私**：收藏 / 历史 / 下载记录均只保存在本机，无广告、无统计、无账号；`allowBackup=false`。
- **界面**：浅色 / 深色 / 跟随系统，Aurora 渐变 + 玻璃卡片风格。

## 界面

| 首页（浅色） | 记录 | 设置 |
| --- | --- | --- |
| ![首页](screenshots/home_light.png) | ![记录](screenshots/records_filled.png) | ![设置](screenshots/settings.png) |

| 首页（深色） | 设置（深色） |
| --- | --- |
| ![深色首页](screenshots/home_dark.png) | ![深色设置](screenshots/settings_dark.png) |

> 截图由 Robolectric 原生图形渲染生成（1179 × 2556）。

## 使用说明

1. 安装 `GitPocket-v1.0.0.apk`（Android 8.0+）。
2. 若当前网络无法打开 GitHub：在首页点「一键开启直连加速」，首次会弹出 Android 的 VPN 授权提示，选择允许。
   - 状态栏会显示 VPN 图标，这是 Android 对 VPN 服务的强制要求；GitPocket **只解析 DNS**，不转发、不记录你的网页与下载流量。
   - 如系统开启了「私人 DNS」，请在系统设置中设为「关闭」或「自动」，否则可能绕过加速。
3. 在搜索框输入仓库、用户名、Issue 关键词或完整网址即可打开；也可从六个快捷入口进入常见页面。
4. 可选：在「设置 → 下载加速」开启网关，默认 `https://gh-proxy.com/`，可填写自建网关（必须为 `https://`）。
5. 网络异常时可在「设置 → 网络体检」查看具体是系统 DNS、加密 DNS 还是 GitHub HTTPS 不通。

## 权限

| 权限 | 用途 |
| --- | --- |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 浏览器与 DNS 解析、网络状态判断 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 加速时保持前台 VPN 服务 |
| `POST_NOTIFICATIONS` | Android 13+ 显示加速状态通知（拒绝后仍可继续使用） |
| `WRITE_EXTERNAL_STORAGE`（≤ Android 9） | 保存下载文件 |

## 构建

环境：JDK 21、Android SDK（compileSdk 34、build-tools 34.0.0）。

```bash
./gradlew assembleDebug
```

Release 签名：在项目根目录放置 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=keystore/gitpocket-release.jks
storePassword=***
keyAlias=gitpocket
keyPassword=***
```

然后执行 `./gradlew assembleRelease`，产物位于 `app/build/outputs/apk/release/app-release.apk`。

## 测试

```bash
./gradlew testDebugUnitTest
```

- `DnsCoreTest`：DNS 报文解析 / 构造、EDNS、压缩指针、缓存、DoH 客户端（16 项）
- `CoreAndroidTest`：链接归一化、记录存储、偏好设置等（11 项）
- `MainUiTest`：Robolectric 界面冒烟测试与浅色 / 深色截图（6 项）

## 已知限制

- 本项目在无真机的云环境中开发，**尚未在实体手机上验证 VPN 授权、前台服务保活与各厂商 ROM 兼容性**；国产 ROM 可能需要在系统设置中允许「后台运行 / 自启动」。
- DNS-only 方案可解决域名解析被污染的问题；若所在网络对 GitHub IP 做了封锁或严重限速，仍需网络层代理，本应用不提供该能力。
- 下载加速网关为第三方公共服务，可用性和速度不受本项目控制，建议需要时替换为自建网关。
- 请遵守所在地区的法律法规与 GitHub 服务条款。

## 免责声明

本项目为独立开发的学习与效率工具，与 GitHub, Inc. 无任何关联。GitHub 是 GitHub, Inc. 的商标。

## License

[MIT](LICENSE)