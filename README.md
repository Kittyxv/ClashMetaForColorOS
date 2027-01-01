# ClashMetaForColorOS

基于 [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid)（v2.11.39）修改的 **ColorOS 定制版**，核心是适配 ColorOS 16 / 17 的「流体云」状态栏胶囊与实时卡片，并补上主题色切换和若干界面细节优化。

> 本项目是非官方修改版，与 MetaCubeX / OPPO 均无关联。
> 遵循 **GPL-3.0** 协议开源，详见文末「许可与致谢」。

---

## 功能特性

- **ColorOS 流体云（重点）**：走 Android 16 标准 **Live Updates** 通道，ColorOS 16/17 会把通知渲染为状态栏胶囊 + 展开卡片，无需 OPPO 商务白名单或私有 SDK。
  - 胶囊短文案显示当前下载速率：`0K`（无流量）/ `1.2M` / `12M` / `123M`，数字最多三位、超 999 自动进位换单位，避免把状态栏其他图标挤出屏幕；
  - 展开卡片标题显示「规则模式 · 配置名」，副标题显示「节点：当前节点 · 已转发流量」；
  - 卡片上带「断开」和「规则 / 全局一键切换」两个按钮（自 1.0.1 起）；以上内容均可在 设置 → 应用 → 服务 里单独开关；
  - 前台服务通知与原版一致（独立通知 id `nf_fluid_cloud`），流体云通知被系统回收/划掉不会影响 VPN；
  - 需要 Android 16（API 36）及以上；首次使用要在系统里为本应用打开「实时更新 / 流体云」开关（系统默认关闭，设置页提供了直达入口）。
- **新主页仪表盘（1.0.1）**：
  - 连接后显示「当前节点」卡片：主选择组当前节点、所属组与延迟，整卡点击进代理页；闪电按钮一键测速并自动切到延迟最低的可用节点；
  - 「当前 IP」卡片只在连接后查询当前出口 IP 与地区，延迟测试（Google / GitHub / YouTube / X）同样只在连接后自动进行，可手动重测；
  - 「订阅」卡片（当前激活的是订阅配置且带流量 / 到期信息时显示）：剩余流量、已用 / 总量进度条、到期日与剩余天数（≤7 天标红），点击右上角可直接更新订阅。
- **本地备份 / 恢复（1.0.1）**：设置 → 应用 → 备份与恢复，可把配置、覆写和应用设置导出为 zip 并一键恢复（恢复前需断开连接，恢复后自动重启应用）。
- **FlClash 式秒测速（1.0.2）**：内核新增单节点 URL 测速接口；代理页测速改为逐节点并发、每 220ms 渐进刷新，不再等整组节点全部超时；长按单个节点可只测该节点，测过但失败的节点显示红色「超时」并排在最后；主页闪电按钮「测速并切最快」边测边显示当前最快延迟，拿到结果稳定 0.5 秒即切换，整体最多等 3 秒；主页连通性测试四行也改为各自返回即刷新。
- **主题外观独立页面（1.0.2，参考 FolkPatch 主题功能）**：设置首页新增「主题外观」独立分类，包含：
  - 深色模式；
  - 主题色（原有预设 + 跟随壁纸）与 Android 11+ 的**自定义浅色/深色主题色**（HSV 取色器，运行时通过 ResourcesLoader 覆盖颜色资源，流体云强调色同步）；
  - **AMOLED 纯黑**（深色模式可用，纯黑背景与带细描边的卡片）；
  - **主页壁纸**：从相册选图，支持壁纸模糊（Android 12+ 实时 RenderEffect 高斯模糊）、背景暗化、浅色/深色卡片透明度（毛玻璃半透明卡片），可随时移除；
  - **主页卡片显示开关**（当前节点 / 网络速度 / 出站模式与流量 / 订阅 / 当前 IP / 连通性）与**主页卡片顺序**（拖动列表排序，或在主页长按任意卡片弹出排序框，支持恢复默认）。
- **界面**：原版仪表盘布局基础上做了圆角化与配色调整；主页标题改为大号图标 + 图标下方应用名；设置项、添加配置列表补齐图标；删除「隐藏应用图标」「从最近任务隐藏」以及流体云调试标识等无用项；设置里的滑条两端滑块可完整显示；流体云展开卡副标题可显示当前节点。
- **首次启动免责声明（1.0.2）**：首次打开应用会展示不可跳过的免责声明，说明开源性质、不提供节点/订阅/服务器、遵守当地法律法规与风险自担；同意后进入主页并记住选择。
- **稳定性修复**：修复规则模式下打开国内应用（走 DIRECT）时 `libclash.so` 因 `panic: leaking buffer` 触发原生崩溃导致 VPN 自动断开、流体云卡住的问题——根因是 debug 变体会让 Go 构建带 `debug` tag，`sing` 的调试断言在直连写错误时直接 panic，改用 **release 构建**即可解决（详见 [COLOROS_FLUID.md](COLOROS_FLUID.md)「自动断开的根因」）。

更详细的实现说明、诊断方式与改动清单见 [COLOROS_FLUID.md](COLOROS_FLUID.md)。

## 下载

- 到本仓库的 **Releases** 页面下载 APK：
  - `ClashMetaForColorOS-1.0.2-arm64-v8a.apk`：绝大多数手机安装这个（体积小）；
  - `ClashMetaForColorOS-1.0.2-universal.apk`：全架构通用包（体积大）。
- 应用名 `ClashMetaForColorOS`，包名 `com.clashmetaforcoloros.github`，用 debug keystore 签名（与仓库内 `release.keystore` 一致）。
- 因为包名与原版不同，这是独立应用，可与官方版共存；首次安装需重新授予 VPN / 通知权限并重新导入配置。

## 从源码构建

环境要求：

- OpenJDK 21
- Android SDK Platform 36、Build-Tools 36.0.0、NDK 29、CMake 3.22.1
- Go 1.24+（编译 mihomo 原生库）
- Gradle 8.10.2（或使用仓库内 `gradlew`）

步骤：

```bash
git clone --recursive https://github.com/<你的用户名>/ClashMetaForColorOS.git
cd ClashMetaForColorOS

# local.properties（不入库）
cat > local.properties <<'EOF'
sdk.dir=/path/to/android-sdk
custom.application.id=com.clashmetaforcoloros.github
remove.suffix=true
EOF

# 注意：必须用 release 任务，不要用 Debug 任务
./gradlew :app:assembleAlphaRelease
```

产物在 `app/build/outputs/apk/alpha/release/`。

> **为什么不能用 Debug 构建**：`com.github.kr328.golang` 插件会给 debuggable 变体自动追加 Go `debug` tag，`sing` 的 `Buffer.Leak()` 调试断言会在规则模式直连连接被重置时 `panic: leaking buffer`，导致进程 SIGABRT、VPN 断开。release 构建没有这个 tag，才是可日常使用的版本。
>
> Geo 数据（`app/src/main/assets`）被 `.gitignore` 忽略，首次构建会由 Gradle 任务下载，也可以自行放置 `geoip.metadb` / `geosite.dat` / `ASN.mmdb` / `BundleMRS.7z`。

## 已知限制

- 流体云的胶囊外形、展开卡片样式、动画都由 ColorOS SystemUI 决定，应用只能提供内容与操作按钮，无法自定义外观。
- 若机型/固件未放行 Live Updates，通知会退化为普通进度通知，不影响代理功能。
- 只保留 Android 16+ 的 Live Updates 通道；旧系统使用深色玻璃通知卡兜底。
- 与上游同步更新时，界面与设置文件改动较多，合并可能需要手工解决冲突。

## 许可与致谢

- 本项目继承上游 [ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid) 的 **GNU General Public License v3.0**，原始协议见 [LICENSE](LICENSE)，第三方组件声明见 [NOTICE](NOTICE)。再分发时请保留这两份文件并同样以 GPL-3.0 开源完整源码。
- 内核：[MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo)（`core/src/foss/golang/clash` 子模块）。
- 上游项目与所有贡献者。
- 界面配色与部分交互参考了 [Nrfr](https://github.com/lmh-codes/Nrfr) 与 FlClash 的设计思路。
