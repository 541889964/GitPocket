# GitPocket

轻量、直连、无广告的安卓端 GitHub 浏览器与仓库管理工具。原生 Java + 手写自绘控件，支持 Android 8.0（API 26）及以上。

> 不仅是一个 GitHub 网页壳：内置**仅接管 DNS 的 DoH 加密解析**来避开常见的 DNS 污染，还可以**登录自己的 GitHub 账号，直接管理仓库、上传文件**，并且内置**英译中翻译**（整页 / 选中文字 / 独立文本翻译）。网页与下载流量不会被代理。

当前版本：**v1.0.4**（versionCode 5）。

## 功能

- **英译中翻译**（v1.0.2 新增）：
  - **整页翻译**：点击地址栏右侧「译」按钮，把 GitHub 英文页面翻译成简体中文；翻译时底部显示进度条并可随时取消，完成后按钮高亮，再点一次即可还原英文原文。翻译只替换可见文本节点，保留原有链接、按钮与页面结构，自动跳过代码块、命令行、文件名和已含中文的内容。
  - **长按选中翻译**：在网页中长按选中英文文字，系统浮动工具栏会多出「翻译」菜单项，点击后弹出原文 / 译文卡片，可一键复制。
  - **文本翻译**：首页搜索框下方的「英译中」入口、设置页「文本翻译」或浏览器右上角菜单均可打开文本翻译面板，输入或粘贴最多 5000 字的英文，一键翻译成中文。
  - **自动翻译英文页面**：设置页可开启「自动翻译英文页面」（默认关闭），打开英文 GitHub 页面并加载完成后自动翻译。
  - **多服务回退与术语表**：优先使用 Microsoft 翻译（Edge 新版免鉴权接口），失败时自动切换到 MyMemory 与 Google 翻译；内置约 150 条 GitHub 常用术语（Settings、Issues、Pull Requests、Actions 等），并对结果做缓存与去重。只发送待翻译的文本，不上传账号、Cookie、Token 或浏览记录。
- **GitHub 登录与仓库管理**（v1.0.1 新增）：在「仓库」页使用 Personal Access Token 登录，登录状态加密保存在本机。
  - 查看并搜索自己的仓库（最多 300 个，按最近更新排序），显示公开 / 私有标记、语言、Star 数与更新时间。
  - 新建仓库（可选私有，自动初始化 README）、切换仓库公开 / 私有、删除仓库（需要 `delete_repo` 权限）。
  - 浏览仓库目录与文件；支持**多选上传文件**（单个文件上限 20 MB，同名覆盖前确认），**在线新建文本文件**，**删除文件**，点击文件在浏览器中打开。
  - GitHub 处理可见性切换时存在的异步锁定（`422` / `403 Repository has been locked`）会自动重试并轮询结果，不需要手动狂点刷新。
- **一键直连加速（v1.0.4 全面提速）**：Android `VpnService` 仅拦截 DNS 请求，通过 HTTPS（DoH）解析并支持固定 IP 引导，避免 DNS 污染导致 GitHub 打不开。
  - **双线并发竞速**：以你选择的 DNS 为主线路，同时接入阿里 DNS 与 DNSPod 备用线路；主线路约 160 ms 未返回就并行启动下一条，谁先返回有效结果就用谁，失败线路自动冷却 30 秒并排到后面。
  - **热点域名预取 + 本地缓存**：开启加速后后台并行预取 GitHub 常用域名（github.com、api.github.com、raw / avatars / codeload 等 14 个）并预热 TLS；缓存容量提升到 1024 条，同一域名并发查询自动合并，过期记录支持先返回再后台刷新。
  - **减少无效等待**：IPv4 专线隧道对 AAAA / HTTPS 查询直接本地返回 NODATA，不再浪费两次加密往返；DoH 全部不可用时自动用阿里 / DNSPod 明文 DNS 快速兜底。
- **轻量 GitHub 启动台**：搜索仓库 / 用户 / Issue，快捷进入 Trending、Explore、Star、Issue、PR、通知；最近访问自动记录。
- **内置多标签浏览器**：最多 8 个标签并自动恢复；前进 / 后退、刷新、桌面版 UA、收藏、历史、分享、外部浏览器打开、深色网页适配、文件上传、新窗口 / 弹窗支持。
- **下载加速网关（可选，默认关闭）**：将 Release、Raw、Archive 文件经用户可配置的下载网关下载，网页与登录仍保持直连；内置下载记录与重试。
- **网络体检与诊断日志**：一键并行检测系统 DNS、加密 DNS、GitHub HTTPS 与 raw.githubusercontent.com 连通性；「设置 → 诊断日志」在本机记录 VPN 启动步骤与未捕获异常堆栈，便于定位闪退（不会上传到任何服务器）。
- **记录与隐私**：收藏 / 历史 / 下载记录仅保存在本机，无广告、无统计；GitHub Token 使用 Android Keystore 中不可导出的 AES-256-GCM 密钥加密后存放，不写入日志，也不会上传到第三方；`allowBackup=false`。
- **界面**：浅色 / 深色 / 跟随系统，Aurora 渐变 + 玻璃卡片风格，底部四个 Tab：首页 / 仓库 / 记录 / 设置。

## 界面

| 首页（浅色） | 仓库未登录 | 仓库列表 | 仓库详情 |
| --- | --- | --- | --- |
| ![首页](screenshots/home_light.png) | ![仓库未登录](screenshots/repos_logged_out.png) | ![仓库列表](screenshots/repos_list.png) | ![仓库详情](screenshots/repo_detail.png) |

| 记录 | 设置 | 首页（深色） | 设置（深色） |
| --- | --- | --- | --- |
| ![记录](screenshots/records_filled.png) | ![设置](screenshots/settings.png) | ![深色首页](screenshots/home_dark.png) | ![深色设置](screenshots/settings_dark.png) |

| 文本翻译 | 浏览器地址栏「译」按钮 |
| --- | --- |
| ![文本翻译](screenshots/text_translator.png) | ![浏览器翻译入口](screenshots/browser_translate.png) |

> 截图由 Robolectric 原生图形渲染生成（1179 × 2556）。仓库列表 / 详情截图使用注入的示例数据展示已登录界面；WebView 内的整页 DOM 翻译需在真机运行时执行，无法在无真机环境中截图。

## 使用说明

1. 安装 `GitPocket-v1.0.4.apk`（Android 8.0+）。
2. **登录 GitHub 并管理仓库**：
   - 打开底部「仓库」Tab → 点击「使用 Token 登录」。
   - 点击「1. 去 GitHub 创建 Token（自动勾选权限）」，页面会预填 `repo, read:user, delete_repo` 权限（Classic Token 推荐）。如果你不需要在 App 内删除仓库，可以在 GitHub 页面取消勾选 `delete_repo`；之后删除仓库会提示权限不足。
   - 登录 GitHub 并生成 Token 后复制，回到 GitPocket 粘贴到输入框（也可以点「粘贴」），点击「验证并登录」。
   - 细粒度 Token：需要授予 **Contents 读写**（上传 / 新建 / 删除文件）以及 **Administration 读写**（切换可见性与删除仓库）；入口在登录面板中的「细粒度 Token」。
   - 登录成功后即可在仓库列表点进任意仓库：**上传文件**（可多选，单个文件 ≤ 20 MB，同名文件会先确认再覆盖）、**新建文件**（文本内容在线编辑）、**删除文件**（右侧删除图标）、以及右上角「更多」中的浏览器打开、复制链接、切换公开 / 私有、删除仓库。
   - 仓库可见性切换由 GitHub 异步处理，通常需要几秒；App 会自动等待并刷新结果。若提示正在处理，请稍等片刻后再操作。
   - 退出登录会在「仓库」页账号卡片右侧点击「退出」，本机加密保存的 Token 会被删除。
3. **直连加速**：
   - 在首页点「一键开启直连加速」，首次会弹出 Android 的 VPN 授权提示，选择允许。
   - 状态栏会显示 VPN 图标，这是 Android 对 VPN 服务的强制要求；GitPocket **只解析 DNS**，不转发、不记录你的网页与下载流量。
   - 连接成功后会立即在后台预取 GitHub 常用域名，首次打开 GitHub 页面通常直接命中缓存；一般无需手动切换 DNS 线路。
   - 如系统开启了「私人 DNS」，请在系统设置中设为「关闭」或「自动」，否则可能绕过加速。
   - 如果开启加速时仍然闪退：重新打开 App → 「设置 → 诊断日志」→「复制」，把日志反馈到 GitHub Issues。日志只包含设备型号、系统版本、VPN 启动步骤和异常堆栈，不含 Token 或浏览内容。
4. **翻译英文内容**：
   - 在网页中点击地址栏右侧圆形「译」按钮翻译整页（翻译中底部会出现进度条，可点「取消」）；翻译完成后按钮变为实心高亮，再点「译」恢复英文原文。
   - 长按选中网页里的英文文字，在系统浮动菜单中点击「翻译」查看中文译文。
   - 在首页点「英译中」卡片，或浏览器菜单 →「文本翻译 英 → 中」，输入或粘贴英文后点「翻译成中文」。
   - 需要打开英文页面自动翻译时，在「设置 → 翻译」开启「自动翻译英文页面」。
5. 在首页搜索框输入仓库、用户名、Issue 关键词或完整网址即可浏览；也可从六个快捷入口进入常见页面。
6. 可选：在「设置 → 下载加速」开启网关，默认 `https://gh-proxy.com/`，可填写自建网关（必须为 `https://`）。
7. 网络异常时可在「设置 → 网络体检」查看具体是系统 DNS、加密 DNS 还是 GitHub HTTPS 不通。

## 权限

| 权限 | 用途 |
| --- | --- |
| `INTERNET` / `ACCESS_NETWORK_STATE` | 浏览器、GitHub API 与 DNS 解析、网络状态判断 |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` | 加速时保持前台 VPN 服务 |
| `POST_NOTIFICATIONS` | Android 13+ 显示加速状态通知（拒绝后仍可继续使用） |
| `WRITE_EXTERNAL_STORAGE`（≤ Android 9） | 保存下载文件 |

GitHub Token 加密使用 Android Keystore，不需要额外权限；上传文件使用系统文件选择器，不需要存储权限。

## 构建

环境：JDK 21、Android SDK（compileSdk 34；AGP 9.5.3 会使用其默认的 Build Tools 36.0.0）。

```bash
export JAVA_HOME=$HOME/toolchain/jdk21
export ANDROID_HOME=$HOME/android-sdk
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

> v1.0.1 起 Release 暂时关闭了 R8 / 资源压缩（`minifyEnabled false` / `shrinkResources false`），以排除混淆变量并方便对照诊断闪退；代价是安装包略大于 v1.0.0。

## 测试

```bash
./gradlew testDebugUnitTest
```

- `DnsCoreTest`：DNS 报文解析 / 构造、EDNS、压缩指针、NODATA、缓存 / stale、DoH 客户端竞速 / 失败切换 / 合并请求 / 后台刷新（22 项）
- `CoreAndroidTest`：链接归一化、记录存储、偏好设置等（11 项）
- `GitHubClientTest`：GitHub 用户 / 仓库 / 文件列表 JSON 解析、URL 编码、AuthStore 非敏感字段（7 项）
- `TranslateEngineTest`：翻译术语表、批量去重与缓存、Edge 主服务、MyMemory / Google 回退与冷却、全失败提示、分块与进度、异步主线程回调、内置 JS 资源打包（8 项）
- `VpnCompatTest`：Android 版本兼容回归测试，确认 `setMetered` 仅在 API 29+ 调用、AAAA / HTTPS 本地 NODATA（2 项）
- `DohLiveTest`：可选的**真实网络 DoH 加速测试**，设置 `GITPOCKET_LIVE_DNS=1` 后运行，测量生产客户端冷解析、缓存命中与 TLS 复用耗时；未设置时自动跳过。
- `MainUiTest`：Robolectric 界面冒烟测试、四个 Tab 切换、登录面板与诊断日志入口、首页 / 菜单翻译入口与文本翻译弹层、浅色 / 深色截图（10 项）
- `RepoSnapshotTest`：注入示例数据渲染已登录仓库列表 / 详情并生成截图（1 项）
- `GitHubLiveApiTest`：可选的**真实 GitHub API 冒烟测试**，未设置环境变量时自动跳过。设置 `GITPOCKET_LIVE_TOKEN`（需要 `repo` 与 `delete_repo` 权限的 Token）后运行，会在你的账号下创建唯一命名的临时私有仓库，完整验证：读取用户 → 建仓 → 列表 → 上传 / 覆盖 / 子目录 → 公开 / 私有切换 → 删除文件 → 删除仓库 → 验证 404，最后确保清理临时仓库。
- `TranslateLiveTest`：可选的**真实翻译接口冒烟测试**，设置 `GITPOCKET_LIVE_TRANSLATE=1` 后运行，用生产翻译引擎验证真实英文 → 简体中文翻译链路；未设置时自动跳过。

```bash
GITPOCKET_LIVE_TOKEN="$(cat ~/.ci_pat)" ./gradlew testDebugUnitTest --tests com.gitpocket.app.github.GitHubLiveApiTest
GITPOCKET_LIVE_TRANSLATE=1 ./gradlew testDebugUnitTest --tests com.gitpocket.app.translate.TranslateLiveTest
GITPOCKET_LIVE_DNS=1 ./gradlew testDebugUnitTest --tests com.gitpocket.app.dns.DohLiveTest
```

运行完整的离线单元测试（`TranslateLiveTest` 与 `GitHubLiveApiTest` 自动跳过）：

```bash
./gradlew testDebugUnitTest
```

> 如果测试环境经过 TLS 代理，需要让测试 JVM 信任系统 CA（例如 `JAVA_TOOL_OPTIONS="-Djavax.net.ssl.trustStore=/etc/ssl/certs/java/cacerts"`）。

## 更新日志

### v1.0.4

- 全面重构 DNS 加速链路：新增**阿里 DNS + DNSPod 双线并发竞速**，主线路约 160 ms 未响应即启动下一条备用线路，失败线路自动冷却 30 秒并按实测延迟排序，解决此前主 DNS 抖动时每次查询都要等 5 秒才失败的问题。
- 加速缓存从 256 条提升至 1024 条，支持 6 小时 stale-while-revalidate（过期先返回、后台刷新），同一域名并发查询自动合并；不再缓存 SERVFAIL / REFUSED 等临时失败。
- 开启加速后后台并行预取 14 个 GitHub 热点域名并预热 DoH TLS 连接；DoH 查询线程从 6 个增至 12 个。
- IPv4 专线隧道对 AAAA / HTTPS 查询直接本地返回 NODATA，每个域名减少两次无用的 DoH 往返；DoH 全部失败时自动回退到阿里 / DNSPod 明文 DNS（900 ms 超时）。
- 网络体检复用同一个 DoH 客户端与缓存，减少重复解析与等待；界面文案同步更新为双线加速说明。
- 内置浏览器 WebView 为当前标签启用高优先级渲染并预栅格化离屏标签，切换与滚动更流畅。
- 新增 DNS 竞速、失败切换与冷却、并发合并、stale 后台刷新、NODATA 等 5 项单元测试及可选真实网络 `DohLiveTest`；版本号升级至 `1.0.4`（versionCode 5）。

### v1.0.3

- 修复 Android 8 / 9 开启直连加速时报 `NoSuchMethodError: setMetered` 的问题：`VpnService.Builder.setMetered(boolean)` 仅存在于 Android 10（API 29）及以上，现改为 API 29+ 才通过反射调用，旧系统直接跳过并继续建立 DNS 通道。
- 修复 Android 8 / 9 搜索链接编码兼容问题：`URLEncoder.encode(String, Charset)` 需要 API 33，改用兼容的 UTF-8 字符串重载。
- 移除主题中需要 API 27 的 `windowLightNavigationBar` 属性，统一由 `WindowInsetsControllerCompat` 设置浅色 / 深色导航栏图标。
- 新增 `VpnCompatTest` 版本兼容回归测试；Android Lint `NewApi` 检查零错误；版本号升级至 `1.0.3`（versionCode 4）。

### v1.0.2

- 新增英译中翻译：地址栏「译」整页翻译与原文还原、翻译进度条与取消、长按选中文字「翻译」、首页 / 设置 / 浏览器菜单的文本翻译，以及「自动翻译英文页面」开关（默认关闭）。
- 新增翻译引擎：Microsoft 翻译（Edge 免鉴权接口）优先，失败自动回退 MyMemory / Google；支持批量去重、术语表、内存 + 本机缓存、分块进度和友好的失败提示。
- 包含此前已构建的 v1.0.1 全部改动：GitHub Token 登录与加密存储、仓库列表 / 新建 / 删除 / 可见性切换、文件浏览 / 上传 / 新建 / 删除，以及直连加速闪退加固（全链路异常捕获、主线程解耦、竞态修复、诊断日志）。
- 版本号升级至 `1.0.2`（versionCode 3）。

### v1.0.1

- 新增「仓库」Tab 与 GitHub Token 登录（Android Keystore AES-256-GCM 加密保存）；支持仓库列表 / 搜索 / 新建、文件与目录浏览、多选文件上传、在线新建文本文件、删除文件、切换公开 / 私有、删除仓库，以及处理 GitHub 可见性切换的异步锁定与重试。
- 加固直连加速 VPN 服务：初始化移出主线程、全链路捕获 `Throwable`、修复读写线程与资源释放竞态、失败路径主动 `stopSelf`；允许本应用的 WebView / API 请求也使用虚拟 DNS。
- 新增本机诊断日志（`设置 → 诊断日志`），记录崩溃堆栈与 VPN 启动步骤。
- Release 构建暂时关闭 R8 / shrinkResources；版本号升级至 `1.0.1`（versionCode 2）。
- 修复自定义胶囊按钮在加权宽度下文字居中偏移的问题；底部导航改为首页 / 仓库 / 记录 / 设置。

### v1.0.0

- 首个版本：首页启动台、多标签浏览器、DNS-only DoH 直连加速、下载加速网关、网络体检、收藏与历史。

## 已知限制

- 本项目在无真机的云环境中开发；v1.0.4 在云端完成了真实网络 DoH 解析实测，但 VPN 路由、预取与各厂商 ROM 兼容性仍需在实体手机上确认；v1.0.3 已根据真机截图修复 Android 8 / 9 上 `VpnService.Builder.setMetered` 引发的加速失败问题，并排查修复了其他高版本 API 兼容问题，但 VPN 授权、前台服务保活与各厂商 ROM 兼容性仍需在实体手机上进一步确认。若开启加速仍有异常，请通过「设置 → 诊断日志」反馈。
- 翻译功能同样尚未在真机上人工验收：整页翻译依赖 WebView 执行 JS 替换可见文本节点（不改网页源代码，不影响登录和表单提交，但极少数动态刷新内容的页面可能需要重新点「译」）；代码块、命令行和文件名会保持英文；单页最多翻译约 600 段 / 60000 字符，超出会提示只翻译前面内容；长按选区翻译依赖系统 WebView 的浮动工具栏菜单。
- 翻译服务使用公开的免鉴权接口（Microsoft Edge 翻译为首选，MyMemory / Google 为备用），并非官方合作接口，没有可用性承诺，未来可能变更或限流；App 已内置回退与冷却机制，如果全部服务不可用会提示「翻译服务暂时不可用，请检查网络后重试」。
- 仓库管理使用 GitHub REST API，受 GitHub 速率限制（认证用户每小时 5000 次）；上传单个文件上限 20 MB（受 GitHub Contents API 与内存限制）。暂不支持读取或编辑二进制文件内容、合并 PR、管理 Issues 等高级操作。
- 细粒度 Token 的仓库访问范围与权限取决于你在 GitHub 上的选择；若操作提示权限不足，请换用带有 `repo, read:user, delete_repo` 的 Classic Token。删除仓库必须要有 `delete_repo` 权限。
- DNS-only 方案可解决域名解析被污染的问题；v1.0.4 已把 DNS 解析优化到毫秒级（云端两次实测生产客户端冷解析约 0.58–0.71 秒、缓存命中 0–2 ms、TLS 复用后新域名约 48–56 ms），但它无法突破运营商对 GitHub IP 的封锁或严重限速，若所在网络对 GitHub IP 限速仍需网络层代理，本应用不提供该能力。
- 下载加速网关为第三方公共服务，可用性和速度不受本项目控制，建议需要时替换为自建网关。
- 请遵守所在地区的法律法规与 GitHub 服务条款。

## 免责声明

本项目为独立开发的学习与效率工具，与 GitHub, Inc. 无任何关联。GitHub 是 GitHub, Inc. 的商标。

## License

[MIT](LICENSE)