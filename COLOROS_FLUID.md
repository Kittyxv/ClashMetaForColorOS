# ColorOS 流体风格界面 + 流体云 + 主题色（ClashMetaForAndroid 2.11.39）

在 [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) v2.11.39 源码基础上的源码级定制，不依赖 Root / Xposed / Shizuku。应用名 **ClashMeta_ColorOSEdition**。包含三部分：

1. **ColorOS 流体风格界面**：主页改成 FlClash 式仪表盘，设置页改成圆角分组卡片，对话框、底部弹层、列表卡片统一加大圆角。
2. **ColorOS 流体云**（Android 16 Live Updates）：默认关闭，关闭时与原版通知完全一致。
3. **主题色**：默认原版配色，同时作用于界面和流体云。

---

## 一、ColorOS 流体风格界面

### 主页仪表盘

文件：`design/res/layout/design_main.xml`、`design/.../MainDesign.kt`、`design/.../view/SpeedChartView.kt`、`design/.../view/RatioBarView.kt`、`app/.../MainActivity.kt`。

从上到下：

| 区块 | 内容 | 显示时机 |
| --- | --- | --- |
| 标题 | 应用图标 + 应用名 | 一直 |
| 状态卡 | 「运行中 / 已停止」+「X 已转发 / 点此启动」，点击启动或停止。运行中为主题色斜向渐变，右上角叠一团柔光；停止时用原版配色 | 一直 |
| 网络速度 | 最近 30 秒的下载（主题色，带渐变填充）/ 上传（中性色）曲线，纵轴按窗口内最大值自适应，最低按 8 KiB/s 算，空闲时的零星流量不会被放大；下方是当前下载 / 上传速率 | 运行中 |
| 出站模式 | 规则 / 全局 / 直连单选，写入本次会话的覆写，与代理页的切换方式相同 | 运行中 |
| 流量统计 | 已转发总量、上传 / 下载累计，以及下载 / 上传占比分段条（类似 ColorOS 存储空间条） | 运行中 |
| 入口 | 代理、配置、外部资源 | 配置一直显示；代理在运行中显示；外部资源在运行中且有外部资源时显示 |
| 更多 | 日志、设置、帮助、关于 | 一直 |

数据来源：每秒从服务进程取一次当前速率（新增 `IClashManager.queryTrafficNow()`）；`core/.../util/Traffic.kt` 新增 `uploadBytes()` / `downloadBytes()`，把 native 层压成 32 位的数值还原成字节数，用来画曲线和算占比。

### 其他页面

| 位置 | 改动 |
| --- | --- |
| 设置页（`preference/Screen.kt`、`Category.kt`、`Tips.kt`、`preference_category.xml`） | 每个分类下的设置项收进一张 16dp 圆角卡片，项与项之间的分隔线与标题文字对齐；分类标题与卡片内图标左缘对齐；分类标题和提示之后另起一张卡片 |
| 设置首页（`design_settings.xml`、`SettingsDesign.kt`） | 应用 / 网络 / 覆写 / Meta 功能四项放进一张分组卡片 |
| 对话框（`values/themes.xml`、`bg_dialog_fluid.xml`） | 普通对话框与 Material 对话框 24dp 圆角 |
| 底部弹层（`bg_bottom_sheet.xml`） | 顶部 24dp 圆角 |
| 标题栏（`common_activity_bar.xml`） | 标题加粗 |
| 列表卡片 | 配置卡片 16dp 圆角（`bg_b.xml`，按压水波纹按圆角裁切：`fg_fluid_card.xml`）；代理卡片 10dp；大按钮卡片 16dp |
| 背景色（`colors.xml`） | 浅色背景 `#FAFAFA` → `#F4F5F7`，衬出白色卡片 |
| 样式与尺寸（`values/styles.xml`、`dimens.xml`） | `Widget.Fluid.*` 文字 / 卡片样式，仪表盘、分组卡片、对话框的尺寸 |

---

## 二、ColorOS 流体云

### 开关

入口：**设置 → 应用 → 服务 → 流体云**，默认关闭。连接期间开关不可改，需先断开。

| 流体云 | 显示流量 | 连接时的通知 |
| --- | --- | --- |
| 关 | 开 | 原版动态通知（`DynamicNotificationModule`） |
| 关 | 关 | 原版静态通知（`StaticNotificationModule`） |
| 开 | 开 | 原版前台服务通知 + `FluidCloudModule` 独立发布：胶囊显示下载速率，卡片显示速率、累计流量和占比条 |
| 开 | 关 | 原版前台服务通知 + `FluidCloudModule` 独立发布：只显示配置名和「正在运行」，不显示速率 |

VPN 模式（`TunService`）和仅代理模式（`ClashService`）用同一套判断。流体云关闭时不会请求胶囊，也不会创建 `fluid_cloud_live` 渠道。

**前台服务通知与流体云通知分离**：前台服务通知始终由原版 `StaticNotificationModule` / `DynamicNotificationModule` 负责（`clash_status_channel`、id `nf_clash_status`），与原版行为一致；流体云通知用独立 id `nf_fluid_cloud` 单独发布。系统 / ColorOS 回收、划掉或限流流体云通知都不会影响前台服务通知。

**流体云与 clashRuntime 完全解耦**：`FluidCloudModule` 不再作为 `Module` 安装进 VPN 运行时；`TunService` / `ClashService` 在 `onCreate` 里用独立的 `SupervisorJob` 协程启动它，`onDestroy` 时停止。发布器内部所有代码（注册广播、发布通知、OPPO 意图共享）都有兜底 `try/catch`，任何异常只会让发布器自己退出，不可能冒泡到 `clashRuntime` 连带取消模块、关掉 VPN。

### 实现（`service/.../clash/module/FluidCloudModule.kt`）

Android 16+（API 36）主通道按 Google Live Updates 规范实现，ColorOS 16/17 会把这条通知渲染成状态栏胶囊 + 展开卡片：

| 条件 | 实现 |
| --- | --- |
| 权限 | `AndroidManifest.xml` 声明 `android.permission.POST_PROMOTED_NOTIFICATIONS`（普通权限，安装即授予） |
| 请求提升 | 写入 extra `android.requestPromotedOngoing=true`（兼容 API 36.0 与 36.1+） |
| 胶囊文案 | `setShortCriticalText()`：刻意做窄，避免把状态栏右侧的 VPN 等图标挤掉——**速度为 0（不足 1 KiB/s）显示 `0K`**（不再显示「已连接」）；有速度时只显示「数字 + 单位」不带 `/s`：`1.2M` / `12M` / `123M` / `1.0G`。数字最多三位，满 999.5 自动进位换单位（999K → 1.0M，999M → 1.0G），整条最长 4 字符，比 `0K` 还窄；「显示流量」关闭时不设置 |
| 展开卡 | 标题 = 配置名；正文 = `↑ 上传/s   ↓ 下载/s`；副标题 = `已转发 1.2 GiB`；带 **「断开」** 按钮（自有广播 `ACTION_CLASH_REQUEST_STOP` → `CloseModule`）。「显示流量」关闭时正文为「正在运行」、无副标题 |
| 占比条 | 「显示流量」打开时用 `Notification.ProgressStyle` 画一条**静态**占比条：主题色一段是下载、浅色一段是上传（按已转发流量的千分比），左右两端是下载 / 上传图标；`setStyledByProgress(false)`、不显示滑块。不用不定进度条，卡片里不会一直播放加载动画；还没有流量时整条为浅色。「显示流量」关闭时用标准样式 |
| 颜色 | 胶囊、占比条和两端图标跟随主题色：界面把叠加后的 `colorPrimary` 写进 `ServiceStore.fluidCloudAccent`，「原版配色」写 0，服务端用默认蓝 `#2B7BFF`。改主题色后**下次连接生效** |
| 硬性条件 | `setOngoing(true)`、`setContentTitle(...)`、`setColorized(false)`、**不设置任何 RemoteViews**、渠道 `fluid_cloud_live`（模块启动时创建，IMPORTANCE_DEFAULT，无声无震） |
| 刷新节奏 | 正文 / 短文案 / 累计流量 / 占比（1% 粒度）都没变化时**不重发**，最多 15s 一次心跳；内容变化时最高 2s 一次；熄屏时不刷新（亮屏后立即恢复） |
| 通知被回收后的恢复 | `deleteIntent`（被划掉 / 被系统收回）**不再停止更新**，只记一条诊断日志；每次更新前用 `NotificationManager.activeNotifications` 检查 `nf_fluid_cloud` 是否还在系统里，不在了且距上次发布 ≥8s 就补发（两次补发至少隔 10s），流体云不会「卡住不动」 |
| 稳定性 | 发布器整体跑在独立 `SupervisorJob` 协程里，外层 + `update()` 全量 `try/catch`；所有广播接收器注销都有 `try/catch`；服务结束时代码主动取消 `nf_fluid_cloud` |
| 兼容（Android 15 及以下） | 深色玻璃 RemoteViews 卡片：收起时左边是主题色圆点 + 配置名 + `↑ 上传/s · 已转发 X`，右边突出下载速率；展开时是下载 / 上传两行（带图标）+ 占比条 + 累计流量；都带「断开」按钮。「显示流量」关闭时只显示「正在运行」，没有展开卡 |
| OPPO 意图共享（可选） | `OplusFluidCloudBridge`（`IntelligentIntent` / `shareIntent`）：**只有 intentName / entityName / serviceId / launcherServiceId 四项标识全部填写才启用**，默认（留空使用样例标识）完全不调用系统 Provider，与原版一致；启用后返回 10101001 / 10101002 / 10103005（无权限、未进白名单）立即停用，无响应或其他错误码**连续 3 次**失败后停用，创建失败时每 30s 重试一次。停用只针对本次连接，下次连接重新尝试 |
| 进度状态 | 只有用内置样例标识（`Example.Progress` / `TAXI`）时才附带样例里的 `vehicle_coming`；填了自己的意图名或实体名后不再发送 milestone |

### 使用步骤（真机）

1. 安装 APK，在 **设置 → 应用 → 服务** 打开「流体云」，然后连接一次（VPN 或仅代理模式都行），让应用创建 `fluid_cloud_live` 渠道。
2. 打开 **设置 → 应用 → 服务 → 「开启系统流体云授权」**（或手动到 `应用信息 → 通知 → 在"实时更新"上显示实时提醒` / `设置 → 通知与控制中心 → 流体云`），打开本应用开关——**系统默认关闭**。
3. 重新连接代理：状态栏出现胶囊（图标 + 短文案），下拉通知栏顶部为系统展开卡（配置名 / 速率 / 累计 / 占比条 / 「断开」）。
4. 若机型/固件未放行，会退化为普通进度通知，不影响代理。

> 胶囊与展开卡的外观由 ColorOS SystemUI 决定，应用只能提供内容、颜色和操作按钮。

### 诊断日志（排查「自动断开 / 流体云卡住」）

VPN 服务（`:background` 进程）会把关键事件写进 `cacheDir/logs/clash-<毫秒时间戳>.log`，行格式与内核日志一致，**应用内「日志」页会把它当成一份普通日志列出**，直接点开就能看 / 导出，不需要 root 或 adb。每次连接开始一个新文件。

记录内容（文件里每行都带 `[vpn]` / `[fluid]` / `[crash]` / `[env]` 标签）：

| 标签 | 内容 |
| --- | --- |
| `[env]` | 机型、Android 版本、ROM 版本（`Build.DISPLAY` / `INCREMENTAL`）、包名、是否已忽略电池优化、通知是否开启、`canPostPromotedNotifications()`、`fluid_cloud_live` 渠道重要性 |
| `[vpn]` | `onCreate` / `onStartCommand` / `onDestroy`（带 reason）/ `onRevoke`（VPN 被系统或其它 VPN 抢走）/ `onTrimMemory` / `onLowMemory`；`tun opened`；`close requested`（收到停止广播）；`config changed`（配置重载触发重启）；`runtime finally` |
| `[proxy]` | 仅代理模式的 `ClashService` 同一套事件 |
| `[fluid]` | 发布器启动（SDK、是否支持 Live Updates、是否显示流量、意图共享是否配置）、`screen on/off`、`profile changed`、`delete intent received`、`fluid notification not in system, re-posting`、`publisher stopped`，以及每 15s 一条心跳：进程重要度（`importance`，100=前台 125=可见 200=可感知 300=服务 400=缓存/后台）、当前还在系统里的通知 id 列表、亮灭屏 |
| `[crash]` | `:background` 进程里 Java 未捕获异常（线程名 + 完整堆栈），记完再交给原有处理器 |
| `[dead]` | 主进程发现 `:background` 进程意外消失（`onServiceDisconnected`）时，把系统 logcat 里 `Go` / `DEBUG` / `libc` / `AndroidRuntime` / `ClashMetaForAndroid` / `LwIP` 标签的近期输出落到一份新的 `clash-<毫秒>.log` 里（Go panic、原生崩溃信号、Java 崩溃堆栈都在这里）；此时 `[vpn]` 那份日志通常停在最后一条心跳、没有 `onDestroy`。注意：应用切到后台时主进程会解绑（原版行为），所以后台被杀时这条不一定产生 |
| `[exit]` / `[exit-trace]` | 每次连接开始（新日志文件开头）写入 `ApplicationExitInfo`（Android 11+）：系统记录的 `:background` / 主进程最近几次退出原因——`time`、`pid`、`reason`（`REASON_SIGNALED` / `REASON_CRASH` / `REASON_CRASH_NATIVE` / `REASON_ANR` / `REASON_LOW_MEMORY` / `REASON_USER_REQUESTED` / `REASON_FREEZER` …）、`status`（`REASON_SIGNALED` 时是信号编号：9=SIGKILL 被杀，11=SIGSEGV 原生崩溃，6=SIGABRT 通常为 Go panic abort）、`importance`、`desc`。`[exit-trace]` 从退出 trace（tombstone protobuf，最多读 256KB）里抽出可打印字符串：崩溃线程名、`libclash.so` 等 so 名、函数符号名（如 `runtime.abort`、`art_quick_invoke_static_stub`…） |
| `[go-stderr]` | Go 运行时的 panic / fatal error 原文与 goroutine 栈。Go 的崩溃输出写的是 fd 2，而 Android 应用进程的 fd 2 默认是 `/dev/null`、会全部丢失；现在 native 的 `coreInit` 里用 `dup3` 把 fd 2 重定向到 `<cache>/logs/go-stderr.log`，下次连接开始时把内容抄进诊断日志再清空（`go-stderr.log` 本身不在日志列表里，内容都在 `[go-stderr]` 行里） |

判断上次断开原因：最新日志文件开头的 `[exit]` 记录 ——
- `REASON_LOW_MEMORY` / `REASON_SIGNALED status=9` / `REASON_FREEZER` / `REASON_USER_REQUESTED` → 系统或用户结束了进程（不是崩溃）；
- `REASON_CRASH_NATIVE` / `REASON_SIGNALED status=11/6` / `REASON_CRASH` → 崩溃，配合 `[dead]` 里的 logcat 堆栈或 `[exit-trace]` 定位。

怎么判断：

- 日志在 `onDestroy ... onDestroy completed` 正常收尾 → 是应用内某条路径主动停了连接（看上一行 reason / close requested / config changed）。
- 日志里出现 `onRevoke` → VPN 权限被系统或另一个 VPN 应用抢走。
- 日志里有 `[crash]` → Java 崩溃，堆栈直接指出位置。
- **日志在某条 `heartbeat` 之后戛然而止、没有 `onDestroy`** → `:background` 进程被系统直接杀掉（看最后一条心跳的 `importance` 和亮灭屏状态：灭屏 + importance 变成 400/下降尤其说明是后台冻结/清理）。

对应的系统设置（ColorOS）：**设置 → 应用 → 应用信息 → ClashMeta_ColorOSEdition → 耗电管理**：打开「允许后台运行」/「允许自启动」，并在最近任务里给应用加锁。

---

## 三、主题色

入口：**设置 → 应用 → 界面 → 主题色**，切换后重建页面。主题色同时作用于主页仪表盘（状态卡渐变、速度曲线、占比条）和流体云（下次连接生效）。

| 选项 | 效果 |
| --- | --- |
| 原版配色（默认） | 不叠加任何样式，保持上游 `#1e4376`（浅色）/ `#1976d2`（深色）；流体云用默认蓝 |
| 跟随壁纸 | 只在 Android 12+ 列出，读系统按壁纸生成的 `system_accent1_600`（浅色）/ `system_accent1_500`（深色） |
| 流体蓝 / 潮汐青 / 青山绿 / 鎏金黄 / 霞光橙 / 绯樱粉 / 星云紫 | 固定预设，取值见 `colors_fluid.xml` |

| 位置 | 说明 |
| --- | --- |
| `design/.../theme/AccentColor.kt` | 9 个选项及各自的明 / 暗叠加层；`applyTo()` 在 Activity 主题上覆盖 `colorPrimary`、`colorAccent`、`colorControlActivated` 等，「原版配色」直接跳过 |
| `design/res/values/themes.xml` | 14 个预设叠加层（7 色 × 明/暗），以及「跟随壁纸」在低版本上的空占位 |
| `design/res/values-v31/themes.xml` | 「跟随壁纸」叠加层 |
| `design/res/values/colors_fluid.xml` | 预设色取值 |
| `design/.../store/UiStore.kt` | `accentColor`（键 `accent_color`，默认 `Default`；Android 12 以下读到「跟随壁纸」时按原版配色处理） |
| `app/.../BaseActivity.kt` | `applyDayNight()` 应用明暗主题后调用 `uiStore.accentColor.applyTo(...)`，再由 `syncFluidCloudAccent()` 把主色交给服务进程（只在变化时写入） |
| `service/.../store/ServiceStore.kt` | `fluidCloudAccent`（键 `fluid_cloud_accent`，默认 0 = 原版配色） |
| `design/.../AppSettingsDesign.kt` | 「界面」分类的「主题色」下拉 |

之前没改过主题色的用户升级后是原版配色。

---

## 三、四、2026-12-31 晚间：改名 + 设置/主页 UI 调整

- **应用名 / 包名**：`ClashMeta_ColorOSEdition` → **`ClashMetaForColorOS`**（所有语言 `strings.xml`）；包名从 `com.github.metacubex.clash.alpha` 改为 **`com.clashmetaforcoloros.github`**（`build.gradle.kts` 里 `applicationId` 默认值改了，`remove.suffix` 默认 `true`，`local.properties` 也写了 `custom.application.id=com.clashmetaforcoloros.github` 与 `remove.suffix=true`；版本名变成 `2.11.39`，不再带 `.Alpha`）。包名变了，属于新应用，旧包可单独卸载。
- **原版 UI 备份**：改动前把 `design/src/main`、`app/src/main/{java,res}`、`app/src/main/AndroidManifest.xml`、两个 `build.gradle.kts` 打包到 `backup/ui-before-coloros-restyle-20261231.zip`，并留了旧包 `backup/ClashMeta_ColorOSEdition-2.11.39-before-restyle-arm64-v8a.apk`。要回退：解压 zip 覆盖对应目录（或直接装旧 APK）即可。
- **设置 → 应用**：
  - `ic_fluid_palette` / `ic_fluid_cloud` 两个自绘矢量补上 `android:tint="?attr/colorControlNormal"`，白色背景下可见（和内置图标一致）；
  - 删除「隐藏应用图标」（hideAppIcon）与「从最近任务隐藏」（hideFromRecents）两个开关，`AppSettingsDesign` 去掉 `onHideIconChange` 参数，`AppSettingsActivity` 同步删掉对应回调；
  - 删除流体云的 4 个调试输入项：`intentName` / `entityName` / `fluidCloud serviceId` / `launcher serviceId`（`ServiceStore` 里的键和 `FluidCloudModule` 里的 `bridgeConfigured` 逻辑保留，默认不调用 OPPO Provider）。
- **设置 → 网络 / 覆写 / Meta 功能**：所有设置项补齐图标。新增 16 个 Material 矢量图标（`drawable/ic_material_*.xml`：language、tune、security、lock、alt_route、settings_ethernet、account_tree、api、call_split、compare_arrows、policy、privacy_tip、swap_horiz、route、router、memory，统一 `android:tint="?attr/colorControlNormal"`），其余复用已有 `ic_baseline_*` / `ic_outline_*` / `ic_dashboard_*`。
- **主页标题**：改为纵向布局——`clash` 图标 `dashboard_logo_size` 32dp → **68dp**；应用名放在图标正下方、与图标左缘对齐（都从 `paddingStart 4dp` 开始），`TextView` 用 `app:autoSizeTextType="uniform"`（13sp–26sp、`maxLines=1`）自动缩放，`ClashMetaForColorOS` 不会显示不全。
- **添加配置（新建配置页选项列表）**：`adapter_profile_provider.xml` 行改成圆角卡片：`marginHorizontal=item_header_margin`、`marginVertical=4dp`、`background=@drawable/bg_b`（16dp 圆角、`colorSurface`）、`foreground=@drawable/fg_fluid_card`（圆角水波纹）、`elevation=3dp`、`minHeight=item_min_height`。
- 其余布局（主题色选择、流体云卡片等）未动；`backup/` 目录可随时用于回退。

---

## 三、四、2026-12-31 晚：关闭自动诊断日志

排查期加的诊断日志默认**关闭**，不再自动往 `cacheDir/logs/` 写东西：

- `VpnDebugLog.ENABLED = false`（`service/.../service/util/VpnDebugLog.kt`）：`start()` / `log()` / `error()` 全部直接返回，不再创建 `clash-<时间戳>.log`、不再写 `[env]` / `[vpn]` / `[fluid]` / `[exit]` 心跳；`FluidCloudModule.heartbeat()` 也先判 `isEnabled()`，连 `processState()` 的查询都不做。
- `ServiceDeathLog.dump()` 同样判开关，不再落盘 `[dead]` logcat。
- Go 侧 `core/src/main/golang/native/main.go` 去掉 `startStderrCapture(h)` 调用，不再把 fd 2 重定向到 `cache/logs/go-stderr.log`。
- 应用内「日志」页仍正常可用（手动打开「日志」才记录内核日志，是原版行为，不受影响）。
- 恢复办法：把 `VpnDebugLog.ENABLED` 改回 `true`、`main.go` 里取消注释 `startStderrCapture(h)`，重新打包。

---

## 三点五、自动断开的根因（已修复）

**现象**：规则模式下打开国内应用就可能断开，断开后流体云通知卡在旧数据；全局模式不复现。

**根因**：不是系统杀后台，也不是电池优化，是 **`libclash.so` 原生层 SIGABRT 崩溃**（`ApplicationExitInfo` 记录为 `REASON_CRASH_NATIVE`，`status=6`）。Go 侧崩溃输出原文：

```
panic: leaking buffer
```

来自 `github.com/metacubex/sing/common/buf` 的 `Buffer.Leak()` —— 它只在 Go 构建带 `debug` tag 时 panic（`//go:build debug` → `debug.Enabled = true`），正式构建里只是正常释放。而本工程的 Go 构建插件（`com.github.kr328.golang`）会给 `isDebuggable` 的构建类型自动追加 `debug` tag（用 `go version -m libclash.so` 实测）：

```
debug 构建  : -tags=foss,with_gvisor,cmfa,debug   ← 带 debug，sing 调试断言生效
release 构建: -tags=foss,with_gvisor,cmfa         ← 不带
```

规则模式下国内流量走 DIRECT，应用频繁重置 / 关闭连接，`sing` 的 `bufio` 写 buffer 出错就调用 `buffer.Leak()` → debug 断言 panic → 进程 abort → VPN 断开，通知来不及撤下就卡在旧数据。全局模式走代理栈，这类写错误很少，所以不复现；官方发布包是 release 构建（无 debug tag），所以不断。

**修复**：改用 release 构建（`:app:assembleAlphaRelease`），不再用 `:app:assembleAlphaDebug`。release 包与之前的 debug 包签名相同（仓库没有 `signing.properties`，release 回退到 debug keystore），可以直接覆盖安装。诊断日志（`[vpn]` / `[fluid]` / `[exit]` / `[go-stderr]` / `[dead]`）与流体云功能在 release 包里全部保留。

> 另：日志里偶尔出现 `close requested (stop broadcast)`（连接后瞬间收到停止广播），那是通知「断开」按钮 / 界面开关发出的 `ACTION_CLASH_REQUEST_STOP`，与本次崩溃无关。

---

## 四、构建（离线）

工具链在 `D:\桌面\CE\dev-toolchain`（由 `D:\IDA下载\dev-toolchain.rar` 解压），用同目录的脚本编译：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File D:\桌面\CE\build-offline.ps1
```

- 默认任务改成 `:app:assembleAlphaRelease`（**不要用 `assembleAlphaDebug`**，见「三点五」：debug 变体让 Go 带上 `debug` tag，`sing` 的调试断言会把正常的 buffer 写错误变成 `panic: leaking buffer` 导致原生崩溃）；后面可以跟别的 Gradle 任务；只传 `-Unmap` 会停掉 Gradle 守护进程并取消下面的盘符映射。
- release 首次构建需要联网补 `lint-gradle` / `resourceinspection-annotation` 等仅 release 用到的依赖（`dl.google.com` 的 Maven 可达），装进 `gradle-home` 后即可离线；`GOPROXY=off` 保持。
- 桌面路径含中文，NDK / CMake / ninja 在 Windows 上会出错，所以脚本用 `subst` 把 `D:\桌面\CE` 映射成 `W:` 再编译；`local.properties` 的 `sdk.dir` 因此是 `W:\dev-toolchain\sdk`（该文件不进 git）。
- 不联网：Gradle 带 `--offline`，Go 用 `GOPROXY=off`，并且总是跳过 `:app:downloadGeoFiles`（这个任务会直接从 GitHub 下载 Geo 数据，`--offline` 拦不住），改用 `app/src/main/assets` 里已有的 4 个文件；缺文件时脚本直接报错，不会去下载。

| 组件 | 位置（`W:\dev-toolchain` 下） |
| --- | --- |
| JDK 21 | `jdk\jdk-21.0.13.1+2` |
| Android SDK：platform 35/36、build-tools 35.0.0/36.0.0、NDK 29.0.14206865、CMake 3.22.1 | `sdk` |
| Gradle 8.10.2 / `GRADLE_USER_HOME` | `gradle\gradle-8.10.2`、`gradle-home` |
| Go 1.27.5 / `GOPATH` / `GOCACHE` | `go\go`、`gopath`、`go-build` |
| `ANDROID_USER_HOME`（debug 签名） | `android-user` |
| 仓库镜像 init script | `init-mirrors.gradle` |

- `compileSdk = 36`（Live Updates API），`targetSdk` 保持 35，`gradle.properties` 含 `android.suppressUnsupportedCompileSdk=36`。
- 产物在 `app/build/outputs/apk/alpha/release/`：`cmfa-2.11.39-alpha-arm64-v8a-release.apk`、`...-universal-release.apk` 等；交付到 `dist/` 时命名为 `ClashMeta_ColorOSEdition-2.11.39-arm64-v8a.apk`、`...-universal.apk`。

---

## 五、当前改动清单

```
新增
 design/.../theme/AccentColor.kt
 design/.../view/SpeedChartView.kt、RatioBarView.kt
 design/res/drawable/bg_dashboard_*.xml（7 个）、ic_dashboard_*.xml（7 个）
 design/res/drawable/{bg_dialog_fluid,bg_preference_group,bg_preference_divider,fg_fluid_card,ic_fluid_palette,ic_fluid_cloud}.xml
 design/res/values/colors_fluid.xml、design/res/values-v31/themes.xml
 service/.../clash/module/FluidCloudModule.kt
 service/.../clash/fluid/OplusFluidCloudBridge.kt
 service/res/layout/notification_fluid_cloud{,_expanded}.xml
 service/res/drawable/bg_fluid_cloud_{card,expanded,badge,ratio_fill,ratio_track}.xml
 service/res/drawable/ic_fluid_{stop,download,download_small,upload,upload_small}.xml

修改
 app/src/main/AndroidManifest.xml                     # POST_PROMOTED_NOTIFICATIONS
 app/.../BaseActivity.kt                              # 主题色叠加，主色同步给流体云
 app/.../MainActivity.kt                              # 仪表盘速率、出站模式切换
 build.gradle.kts / gradle.properties                 # compileSdk 36
 core/.../util/Traffic.kt                             # uploadBytes / downloadBytes
 design/.../MainDesign.kt、res/layout/design_main.xml  # 仪表盘
 design/.../SettingsDesign.kt、res/layout/design_settings.xml          # 设置首页分组卡片
 design/.../preference/{Screen,Category,Tips}.kt、res/layout/preference_category.xml  # 设置分组卡片
 design/.../AppSettingsDesign.kt                      # 主题色下拉、流体云开关 / 授权入口 / 标识输入
 design/.../store/UiStore.kt                          # accentColor
 design/res/layout/{adapter_profile,common_activity_bar}.xml
 design/res/drawable/{bg_b,bg_bottom_sheet}.xml
 design/res/values/{colors,dimens,styles,themes}.xml
 design/res/values*/strings.xml                       # 仪表盘 / 主题色 / 流体云文案
 service/.../ClashManager.kt、remote/IClashManager.kt # queryTrafficNow
 service/.../ClashService.kt、TunService.kt           # 流体云打开时安装 FluidCloudModule
 service/.../store/ServiceStore.kt                    # fluidCloud* 配置、fluidCloudAccent
 service/res/values*/strings.xml、ids.xml             # 文案与 nf_clash_stop
```

## 六、验证情况

- 12-27 离线编译 `:app:assembleAlphaDebug` 通过，05:47 出包；修正构建脚本后再编一次也通过，全程没有联网。Kotlin 只有上游原有代码的弃用警告。
- 静态检查：改动和新增的 55 个 XML 都能解析；新增文案在简体、香港、台湾三套翻译里齐全（`format_traffic_speed` 等 3 个纯符号格式标了 `translatable="false"`）；代码和布局引用的 drawable / dimen / color / style / string 都有定义（`application_name`、`launch_name`、`release_name` 由 Gradle `resValue` 生成）；新增的 drawable 都有引用。
- 按要求没有在已连接的平板上安装或测试。仪表盘观感、胶囊是否上岛、占比条两端图标、「断开」按钮，以及 Android 15 及以下的通知卡片，需要在 ColorOS 16/17 设备上确认。

---

## 2027-01-01 1.0.2 预备功能（测试包）

**流体云增强**
- 展开卡标题变成「规则模式 · 配置名」（模式取 `Clash.queryTunnelState().mode`，随模式变化刷新）；设置 → 应用 → 服务 →「卡片标题显示模式」可关。
- 卡片新增第二个 Action：规则 / 全局一键切换（`ACTION_CLASH_REQUEST_TOGGLE_MODE` → app 进程 `ModeToggleReceiver`，走 Session override，与主页/代理页模式切换一致）；按钮文案随当前模式显示目标模式；设置 →「规则 / 全局快捷切换」可关。
- 胶囊短文案保持 `0K` / `1.2M` 等不变。

**本地备份 / 恢复**（设置 → 应用 → 备份与恢复）
- 导出：zip 包含 `meta.json`、`shared_prefs/*.xml`、`databases/profiles*`、`files/{imported,pending,processing}/**`、`files/clash` 下除 Geo 数据外的文件（override.json 等）。
- 导入：先校验 `meta.json` 的 `app=ClashMetaForColorOS`，解压到暂存目录校验后再覆盖；覆盖前要求 VPN 已断开，之后提示并重启应用生效（`killBackgroundProcesses` + `Process.killProcess`）。

**主页连通性测试**（主页最下方卡片，风格跟随全局主题）
- 目标：Google(`/generate_204`)、GitHub、YouTube(`/generate_204`)、X；5s 超时，并发探测，显示 `xx ms` / 超时 / 失败；打开主页自动测一次，右上角刷新按钮手动重测。

### 2027-01-01 测试反馈修复（测试包）

- **流体云模式切换后标题不同步**：根因是原来的 `ModeToggleReceiver` 在 app 进程里用 `withClash`，而 app 进程只有界面可见时才会 `bindService`，点卡片按钮时调用挂起、直到打开应用才真正执行。现在改由服务进程的 `FluidCloudModule` 动态接收 `ACTION_CLASH_REQUEST_TOGGLE_MODE`，直接 `Clash.queryOverride/patchOverride`（Session）并 `sendOverrideChanged()` 触发配置重载，不依赖 app 进程；`ModeToggleReceiver` 已删除。重载完成后 ≤2s 内卡片标题与按钮文案自动更新。
- **备份 / 恢复图标**：`ic_backup_export` / `ic_backup_import` 补上 `android:tint="?attr/colorControlNormal"`，与其它设置项图标一致（之前是白色矢量在白底上不可见）。
- **连通性测试只在连接后**：`MainDesign.setClashRunning` 在「未连接 → 已连接」时才自动发起延迟测试（先等 1.5s 让 VPN 就绪），断开时清空结果并作废在途请求；卡片可见性跟随 `clashRunning`，与速度 / 模式卡片一致。
- **主页当前 IP 卡片**：新增 `ip_card`（`ic_dashboard_ip` + 标题 + 刷新按钮 + 大号 IP + 地区说明），同样只在连接后查询；`ipinfo.io/json` → `api.ip.sb/geoip` → `api.ipify.org` 依次回退，显示 IP 与 `国家/地区 · 城市`。
- 新增 drawable：`ic_dashboard_ip.xml`；新增文案：`dashboard_ip(_retest/_loading/_failed)`、`dashboard_value_placeholder`（4 套语言）。

### 2027-01-01 第三批功能（测试包）

- **订阅信息卡片**（主页，仅激活的是订阅配置且有流量/到期数据时显示）：
  - 大号显示「剩余 xx」；分段条左侧中性色为剩余、右侧主题色为已用；「已用 xx / xx」；「到期 yyyy-MM-dd · 剩 N 天」，≤7 天或已过期标红，无到期时间显示「长期有效」。
  - 数据来自激活配置（`IProfileManager.queryActive()`）已存的 `upload/download/total/expire`（`expire` 为毫秒）。
  - 卡片整体点击进配置页；右上角刷新按钮触发订阅更新（`withProfile { update(uuid) }`），完成后 Snackbar 提示并重新读取；更新中按钮置灰。
- **当前节点卡片**（主页，仅连接后显示）：
  - 显示主 Selector 组（`queryProxyGroupNames(true)` 第一个；全局模式为 `GLOBAL`）当前选中的节点标题、组名与延迟；整卡点击进代理页。
  - 右上角闪电按钮：`healthCheck(group)` 测速 → 按延迟升序取第一个非分组、非 Direct/Reject 等特殊出站且 delay>0 的节点 → `patchSelector` 切换 → Snackbar「已切换到 xxx · N ms」；20s 超时，无可用节点提示「没有可用节点」。只处理可选组，不改 url-test/fallback。
- **流体云显示当前节点**：
  - `ServiceStore.fluidCloudShowNode`（`fluid_cloud_show_node`，默认开），设置 → 流体云「显示当前节点」开关（连接中禁用）。
  - `FluidCloudModule` 每 2s 查询一次主 Selector 组当前节点（`ProxySort.Default`），展开卡副标题变成「节点：xxx · 已转发 xx」（关闭流量显示时只有「节点：xxx」）；缓存避免每秒序列化分组；胶囊短文案不变。

### 2027-01-01 FlClash 式「秒测速」（测试包）

- **内核新增单节点测速**：`core/src/main/golang/native/tunnel/connectivity.go` 新增 `ProxyDelay(name, url, timeoutMs)`（`p.URLTest(ctx, url, nil)`，结果写回节点延迟历史），通过 `tunnel.go` 的 `//export proxyDelay`、`main.c` 的 `nativeProxyDelay`、`Bridge.nativeProxyDelay`、`Clash.proxyDelay` 暴露到 Kotlin，并在 `IClashManager` / `ClashManager` 增加 `suspend fun proxyDelay(name, url, timeoutMs): Int`（-1 表示失败/超时）。
- **主页「测速并切最快」**（`MainActivity.pickFastestNode`）：不再等整组 `healthCheck` 全部结束，改为对主 Selector 组的每个叶子节点并发调用 `proxyDelay`（并发 12、单节点超时 1.5s），结果经 `Channel` 流式汇总；拿到可用结果后稳定 500ms 无更快者立即 `patchSelector` 切换，整体最多等 3s；过程中卡片副标题实时显示「正在测速… 最快 xx ms」。同时修复延迟哨兵值 65535 被当成有效延迟显示/参与比较的问题。
- **代理页测速**（`ProxyActivity.testGroupDelay`）：同样改为逐节点并发 `proxyDelay`（并发 12、单节点超时 2s），测速期间每 220ms 调用 `reloadGroup(keepTesting = true)` 把已返回的延迟渐进刷进列表，全部完成后 `keepTesting = false` 收尾；`ProxyDesign.updateGroup` 新增 `keepTesting` 参数。
- **主页网络连通性**：Google / GitHub / YouTube / X 四行改为各自探测、谁先回来先刷新，单目标超时由 5s 缩到 3s，不必等最慢的那一个。

### 2027-01-01 代理页单节点测速 + 超时显示（测试包）

- **长按节点单测**：`ProxyAdapter` 增加 `longClicked` 回调，`ProxyDesign` 发 `Request.UrlTestSingle(index, name)` 并 Toast「正在测速 xxx…」；`ProxyActivity.testSingleProxy` 调用 `proxyDelay(name, "", 2000)` 后局部刷新该组。
- **超时显示**：Go `convertProxies` 区分「测过但失败」（`delay = -1`）与「从未测过」（`65535`），`ProxySort.Delay` 排序把 -1 也排到最后（`sortDelay`）；`ProxyViewState` 对 `-1` 显示 `proxy_timeout`（超时）并用错误色（选中态保持白色前景）；`ProxyView` 画延迟文本前按 `delayTextColor` 设置颜色。新增 design 文案 `proxy_timeout` / `proxy_testing`（4 语言）。

### 2027-01-01 主题中心（参考 FolkPatch 主题功能，测试包）

- **自定义主题色（Android 11+）**：`AccentColor` 新增 `Custom`，`UiStore.customAccentLight/customAccentDark` 存浅/深两色；`colors_fluid.xml` 增加占位色 `fluid_accent_custom_light/dark` 与 `FluidAccentOverlayCustomLight/Dark` 叠层；`RuntimeColorOverride.createLoader` 通过反射调用 Material 的 `ColorResourcesLoaderCreator`（`ResourcesLoader` + 运行时颜色表）把两个颜色资源替换为用户选的颜色，`BaseActivity.installCustomAccentOverride` 在 `applyTo` 前挂到 `resources` 上。设置项在选中「自定义」后展开「浅色模式主题色 / 深色模式主题色」，用自绘 `ColorPickerView`（HSV 方块 + 色相条）取色。
- **AMOLED 纯黑**：`UiStore.amoledBlack` + `AppThemeAmoled`（windowBackground/colorBackground/colorSurface 纯黑），深色模式时 `BaseActivity.applyDayNight` 在主题色之后叠加；主页卡片用 `cardBackground()` 生成纯黑 + 1px 浅描边，避免黑底上看不出卡片边界；设置项仅深色模式出现。
- **主页壁纸 + 模糊 + 日夜透明度**：`UiStore` 增加 `homeWallpaperEnabled / homeWallpaperBlur(0-30dp) / homeWallpaperDim(0-80%) / homeCardAlphaLight / homeCardAlphaDark(30-100%)`；`design_main.xml` 最底层加 `wallpaper_view`（centerCrop）与 `wallpaper_dim` 黑色遮罩；`AppSettingsActivity.pickWallpaper/removeWallpaper` 通过 SAF 选图并拷贝到 `filesDir/theme/wallpaper`；`MainDesign.applyAppearance()` 在每次 `fetch()` 读取配置、按需解码（长边 ≤1600 降采样）、API 31+ 用 `RenderEffect` 高斯模糊、低版本用低分辨率解码近似模糊；卡片底色统一由 `cardBackground()` 生成（壁纸开启时按浅/深色透明度给 colorSurface 加 alpha + 1px 淡描边），运行中的状态卡渐变也按透明度缩放。
- **主页卡片显示 / 隐藏**：`UiStore.homeShowSpeed / homeShowModeTraffic / homeShowNode / homeShowSubscription / homeShowIp / homeShowLatency`（默认全开）；`MainDesign.updateCardVisibility()` 统一管理 speedCard、modeTrafficRow（新增 id）、nodeCard、subscriptionCard、ipCard、latencyCard 的可见性（移除布局里的 clashRunning 绑定）；设置新增「主页卡片显示」分类。
- **设置 UI**：新增 `preference/Slider.kt` + `preference_slider.xml`（带图标 / 标题 / 数值说明的 SeekBar 设置项）、`dialog_color_picker.xml`、`ColorPickerDialog.kt`、`bg_color_preview.xml`、`ic_dashboard_wallpaper.xml`；`AppSettingsDesign` 增加「主页外观」「主页卡片显示」两个分类与自定义颜色项；`AppSettingsActivity` 增加 `PickWallpaper` / `RemoveWallpaper` 请求；`app/proguard-rules.pro` 保留 Material 颜色表生成器类（反射调用）。

### 2027-01-01 主题外观独立成页 + 滑条修复 + 主页长按排序（测试包）

- **主题外观独立大类**：`SettingsDesign` 新增 `Request.StartTheme`，`design_settings.xml` 顶部新增独立分组卡片「主题外观」（`theme_group`，图标 ic_fluid_palette）；新增 `ThemeDesign` + `ThemeActivity`（Manifest 注册，label=@string/theme_appearance），把深色模式、主题色 / 自定义双色、AMOLED、主页壁纸与四个滑条、主页卡片显示开关、卡片顺序入口全部迁到这里；`AppSettingsDesign` / `AppSettingsActivity` 只保留行为、服务（流体云）、备份恢复，移除了 PickWallpaper/RemoveWallpaper 及相关代码。
- **滑条滑块被吞一半**：`preference_slider.xml` 的 SeekBar 改为 `paddingStart/End = 14dp` + `clipToPadding=false`，拉到最小 / 最大时滑块完整显示。
- **主页长按自定义卡片位置**：新增 `model/HomeCard.kt`（8 张可排序卡片：speed / node / mode_traffic / subscription / entry / more / ip / latency，默认顺序与原布局一致，`parse/encode` 容错补齐）；`UiStore.homeCardOrder` 保存逗号分隔顺序；`dialog/CardOrderDialog.kt`（RecyclerView + ItemTouchHelper 拖动排序，支持恢复默认，`item_card_order.xml` + `ic_dashboard_drag`）；`ThemeDesign` 的「主页卡片顺序」与 `MainDesign` 长按任意卡片（含入口 / 更多里的每一行）都打开该对话框；`MainDesign.applyCardOrder()` 按顺序重排 `dashboard_content` 里的卡片（header 与 status 固定在前两位，重排期间临时关闭 layoutTransition 防闪烁），`applyAppearance()` 每次刷新时同步顺序。

### 2027-01-01 主页卡片长按直接拖动排序（测试包）

- 长按主页任意卡片（含当前节点 / 订阅 / IP / 连通性 / 模式与流量行 / 入口与更多里的每一行）不再弹对话框，而是直接把卡片「拿起来」跟随手指拖动，松手即保存顺序；顶部标题与状态卡固定不可拖动。
- 拖动过程中：卡片轻微放大 / 抬起阴影；越过相邻卡片中心即交换逻辑顺序并让其余卡片平滑让位（基于槽位 top + 高度 + 外边距计算，`applySlotTranslations`）；拖到屏幕上下边缘 72dp 内自动滚动（`dragAutoScroll`）；松手后被拖卡片动画归位并落位（`completeDragOrder` 重排视图、写入 `UiStore.homeCardOrder`）。
- 拖拽不改动视图层级，只在松手后重排，避免触摸目标被移除导致手势中断；拖动 / 归位期间 `applyCardOrder()` 暂缓、`updateCardVisibility()` 会重算槽位。
- 布局 `ScrollView` 新增 `@+id/scroll_root`；设置 → 主题外观里的「主页卡片顺序」拖动对话框仍保留作为备用入口；相关说明文案 4 语言同步更新。

### 2027-01-01 长按拖动改为系统拖放框架 + 首次启动免责声明（测试包）

- **主页卡片拖动重写**：之前基于 OnTouchListener 的手持跟随在真机上长按后收不到后续 MOVE（卡片只抬起不动）。改为使用系统拖放框架：`startDragAndDrop` + 自定义 `CardShadowBuilder`（阴影与原卡片同大、抓取点对齐手指）+ `dashboardContent.setOnDragListener` 接收 `ACTION_DRAG_LOCATION / DROP / DRAG_ENDED`。拖动时原卡片 `alpha=0` 占位，阴影跟手；`updateDragHover` 按阴影中心与相邻槽位中心比较交换顺序，`applySlotTranslations` 让其余卡片平移动画让位；上下边缘 72dp 自动滚动（`dragAutoScroll` + `refreshDragHover`）；松手后卡片从阴影位置动画归位，`completeDragOrder` 重排视图并写入 `UiStore.homeCardOrder`。不再依赖触摸事件连续投递，避免了 ScrollView 拦截/触摸目标丢失导致拖不动的问题。
- **首次启动免责声明**：`UiStore.disclaimerAccepted`（`disclaimer_accepted`）；`MainActivity.main()` 开头 `ensureDisclaimerAccepted()` 弹 `MaterialAlertDialogBuilder`（不可取消、不可点外部关闭），长文说明开源性质（GPL-3.0）、不提供节点/订阅/服务器、遵守当地法律、风险自担、与 OPPO/Clash 无关联；「同意并继续」写入标记并进入主页，「不同意并退出」直接 `finish()`。文案 4 语言（values / zh / zh-rTW / zh-rHK）。
