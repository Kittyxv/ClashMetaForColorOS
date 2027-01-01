package com.github.kr328.clash.service.clash.module

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.compat.registerReceiverCompat
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.constants.Permissions
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.core.util.downloadBytes
import com.github.kr328.clash.core.util.trafficDownload
import com.github.kr328.clash.core.util.trafficTotal
import com.github.kr328.clash.core.util.trafficUpload
import com.github.kr328.clash.core.util.uploadBytes
import com.github.kr328.clash.service.R
import com.github.kr328.clash.service.StatusProvider
import com.github.kr328.clash.service.clash.fluid.FluidCloudIntentBuilder
import com.github.kr328.clash.service.clash.fluid.OplusFluidCloudBridge
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.VpnDebugLog
import com.github.kr328.clash.service.util.sendOverrideChanged
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * ColorOS 流体云发布器。
 *
 * **与 clashRuntime 完全解耦**：不再作为 [Module] 安装进 VPN 运行时，而是由服务在
 * 自己的协程作用域（`SupervisorJob` + `Dispatchers.Default`）里启动；这里的任何异常
 * 都只会结束这个发布器本身，不可能冒泡到 `clashRuntime` 连带取消模块、关掉 VPN。
 * 前台服务通知始终由原版的 [StaticNotificationModule] / [DynamicNotificationModule] 负责，
 * 流体云通知用独立 id [R.id.nf_fluid_cloud] 单独发布，系统回收它不影响前台服务。
 *
 * 主通道（Android 16+，ColorOS 16/17 标准接入方式）：
 *   Live Updates —— 专用渠道上的常驻通知：ongoing + contentTitle + shortCriticalText +
 *   请求 promoted ongoing，且不设置任何自定义 RemoteViews；由系统渲染成状态栏胶囊 / 展开卡片。
 *   显示流量时用 ProgressStyle 画「下载 / 上传占比」条，不显示流量时用标准样式。
 *
 * 兼容通道（Android 15 及以下）：深色玻璃 RemoteViews 通知卡片。
 *
 * 恢复机制：通知被系统清理 / 被划掉（deleteIntent）后**不会停止更新**，
 * 下一次心跳（≤15s）或内容变化时会重新发布，流体云不会「卡住不动」。
 *
 * 可选通道（OPPO 意图共享）：只有四项标识全部填写才启用，默认零调用。
 */
/** 胶囊短文案的速度单位（与 1024 进位对应） */
private val SPEED_UNITS = arrayOf("K", "M", "G", "T")

class FluidCloudModule(private val service: Service) {
    private val store = ServiceStore(service)
    private val notificationManager = NotificationManagerCompat.from(service)
    private val bridge = OplusFluidCloudBridge(service)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val showTraffic: Boolean = store.dynamicNotification

    /** 展开卡标题是否显示「规则模式 · 配置名」 */
    private val showMode: Boolean = store.fluidCloudShowMode

    /** 卡片上是否提供「规则 / 全局模式」切换按钮 */
    private val modeAction: Boolean = store.fluidCloudModeAction

    /** 展开卡副标题是否附带当前节点 */
    private val showNode: Boolean = store.fluidCloudShowNode

    private val accent: Int = store.fluidCloudAccent
        .takeIf { it != 0 }
        ?.let { ColorUtils.setAlphaComponent(it, 0xFF) }
        ?: DEFAULT_ACCENT_COLOR

    /** 占比条里「上传」那一段：主题色的浅色版 */
    private val accentLight: Int = ColorUtils.blendARGB(accent, Color.WHITE, 0.55f)

    /** 深色玻璃卡片上用的主题色：太暗时提亮一档，保证圆点和占比条看得清 */
    private val accentOnDark: Int =
        if (ColorUtils.calculateLuminance(accent) < 0.25)
            ColorUtils.blendARGB(accent, Color.WHITE, 0.35f)
        else
            accent

    private val intentName: String = store.fluidCloudIntentName ?: OplusFluidCloudBridge.SAMPLE_INTENT_NAME
    private val entityName: String = store.fluidCloudEntityName ?: OplusFluidCloudBridge.SAMPLE_ENTITY_NAME
    private val fluidCloudServiceId: String = store.fluidCloudServiceId ?: OplusFluidCloudBridge.SAMPLE_FLUID_CLOUD_SERVICE_ID
    private val launcherServiceId: String = store.fluidCloudLauncherServiceId ?: OplusFluidCloudBridge.SAMPLE_LAUNCHER_SERVICE_ID
    private val entityId: String = "cmfa-" + UUID.randomUUID().toString().substring(0, 8)

    /** 样例里的进度状态（打车的 vehicle_coming）只属于样例意图；填了自己的意图名 / 实体名就不再附带 */
    private val milestone: OplusFluidCloudBridge.Milestone? =
        if (intentName == OplusFluidCloudBridge.SAMPLE_INTENT_NAME && entityName == OplusFluidCloudBridge.SAMPLE_ENTITY_NAME)
            OplusFluidCloudBridge.SAMPLE_MILESTONE
        else
            null

    private val liveSupported: Boolean = Build.VERSION.SDK_INT >= 36

    /**
     * OPPO 意图共享是可选通道：只有四项标识全部填写（用户已拿到 OPPO 正式标识）才启用。
     * 默认（样例标识）完全不调用系统 Provider，与原版保持一致。
     */
    private val bridgeConfigured: Boolean =
        !store.fluidCloudIntentName.isNullOrBlank() &&
        !store.fluidCloudEntityName.isNullOrBlank() &&
        !store.fluidCloudServiceId.isNullOrBlank() &&
        !store.fluidCloudLauncherServiceId.isNullOrBlank()

    private var cloudCreated = false
    private var bridgeDisabled = false
    private var bridgeFailures = 0
    private var lastCloudAttempt = 0L
    private var lastCloudUpdate = 0L

    /** 上一次真正发布通知的时间（elapsedRealtime） */
    private var lastNotify = 0L
    private var lastSignature = ""
    private var lastRecoverAttempt = 0L

    @Volatile
    private var screenOn: Boolean = true

    @Volatile
    private var profileDirty: Boolean = true

    @Volatile
    private var dismissRequested: Boolean = false

    @Volatile
    private var modeToggleRequested: Boolean = false

    /** 当前节点名称缓存：节点切换没有广播，按固定间隔重查，避免每秒都序列化整个分组的节点列表 */
    private var cachedNodeName: String? = null
    private var lastNodeQuery = 0L

    private var screenReceiver: BroadcastReceiver? = null
    private var profileReceiver: BroadcastReceiver? = null
    private var dismissReceiver: BroadcastReceiver? = null
    private var modeToggleReceiver: BroadcastReceiver? = null

    /** 删除意图的 action：通知被划掉 / 被系统收回时系统会发这个广播（只记录，不再停止更新） */
    private val dismissedAction: String = "${service.packageName}.intent.action.FLUID_CLOUD_DISMISSED"

    /** 卡片上的「断开」按钮：发自有广播，交给 CloseModule 结束代理 */
    private val stopPendingIntent: PendingIntent = PendingIntent.getBroadcast(
        service,
        R.id.nf_clash_stop,
        Intent(Intents.ACTION_CLASH_REQUEST_STOP).setPackage(service.packageName),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    /** 卡片上的「切换规则/全局」按钮：服务进程内直接接收并切换会话模式，不依赖应用进程存活 */
    private val modeTogglePendingIntent: PendingIntent = PendingIntent.getBroadcast(
        service,
        R.id.nf_clash_mode,
        Intent(Intents.ACTION_CLASH_REQUEST_TOGGLE_MODE).setPackage(service.packageName),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    /** 通知被划掉 / 被系统收回时系统发出的删除意图 */
    private val deletePendingIntent: PendingIntent = PendingIntent.getBroadcast(
        service,
        R.id.nf_fluid_cloud,
        Intent(dismissedAction).setPackage(service.packageName),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    private val contentPendingIntent: PendingIntent = PendingIntent.getActivity(
        service,
        R.id.nf_clash_status,
        Intent().setComponent(Components.MAIN_ACTIVITY)
            .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
    )

    /** 由服务调用：启动发布协程（重复调用无副作用） */
    fun start() {
        if (job != null) return

        job = scope.launch {
            try {
                runLoop()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                VpnDebugLog.error("fluid", "publisher crashed", t)
                Log.e("FluidCloud publisher crashed: ${t.message}", t)
            }
        }
    }

    /** 由服务调用：服务销毁时停止发布并撤下流体云通知 */
    fun stop() {
        try {
            scope.cancel()
        } catch (_: Throwable) {
        }
    }

    private suspend fun runLoop() = coroutineScope {
        try {
            createNotificationChannel(service)
        } catch (t: Throwable) {
            VpnDebugLog.error("fluid", "create channel failed", t)
        }

        VpnDebugLog.log(
            "fluid",
            "publisher start sdk=${Build.VERSION.SDK_INT} liveSupported=$liveSupported showTraffic=$showTraffic " +
                "bridgeConfigured=$bridgeConfigured fluidCloudEnabled=${store.fluidCloudEnabled}"
        )

        var profileName = StatusProvider.currentProfile
        screenOn = service.getSystemService<PowerManager>()?.isInteractive ?: true
        profileDirty = false

        try {
            // ---- 系统广播：亮 / 灭屏（不需要权限，导出注册） ----
            val sr = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    when (intent?.action) {
                        Intent.ACTION_SCREEN_ON -> screenOn = true
                        Intent.ACTION_SCREEN_OFF -> screenOn = false
                    }
                }
            }
            screenReceiver = sr
            service.registerReceiverCompat(sr, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            })

            // ---- 自有广播：配置加载 / 通知被划掉（仅置位，由循环线程处理） ----
            val pr = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    profileDirty = true
                }
            }
            profileReceiver = pr
            service.registerReceiverCompat(pr, IntentFilter(Intents.ACTION_PROFILE_LOADED), Permissions.RECEIVE_SELF_BROADCASTS)

            val dr = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    dismissRequested = true
                }
            }
            dismissReceiver = dr
            service.registerReceiverCompat(dr, IntentFilter(dismissedAction), Permissions.RECEIVE_SELF_BROADCASTS)

            // ---- 自有广播：卡片上的模式切换按钮（服务进程内直接处理，避免依赖应用进程） ----
            val mr = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == Intents.ACTION_CLASH_REQUEST_TOGGLE_MODE) {
                        modeToggleRequested = true
                    }
                }
            }
            modeToggleReceiver = mr
            service.registerReceiverCompat(mr, IntentFilter(Intents.ACTION_CLASH_REQUEST_TOGGLE_MODE), Permissions.RECEIVE_SELF_BROADCASTS)

            var tick = 0
            var lastScreen = screenOn

            while (currentCoroutineContext().isActive) {
                delay(1_000L)
                tick++

                if (screenOn != lastScreen) {
                    lastScreen = screenOn
                    VpnDebugLog.log("fluid", if (screenOn) "screen on" else "screen off")
                }

                if (profileDirty) {
                    profileDirty = false
                    profileName = StatusProvider.currentProfile
                    VpnDebugLog.log("fluid", "profile changed: $profileName")
                }

                if (dismissRequested) {
                    dismissRequested = false
                    VpnDebugLog.log("fluid", "delete intent received (notification was removed by system/user); will re-post on next update")
                }

                if (modeToggleRequested) {
                    modeToggleRequested = false
                    toggleMode()
                }

                if (screenOn) {
                    update(profileName)
                }

                if (tick % HEARTBEAT_TICKS == 0) {
                    heartbeat(profileName)
                }
            }
        } finally {
            withContext(NonCancellable) {
                unregister(screenReceiver)
                unregister(profileReceiver)
                unregister(dismissReceiver)
                unregister(modeToggleReceiver)
                screenReceiver = null
                profileReceiver = null
                dismissReceiver = null
                modeToggleReceiver = null

                try {
                    notificationManager.cancel(R.id.nf_fluid_cloud)
                } catch (t: Throwable) {
                    VpnDebugLog.error("fluid", "cancel failed", t)
                }
                try {
                    endFluidCloud()
                } catch (t: Throwable) {
                    VpnDebugLog.error("fluid", "endFluidCloud failed", t)
                }

                VpnDebugLog.log("fluid", "publisher stopped")
            }
        }
    }

    private fun unregister(receiver: BroadcastReceiver?) {
        if (receiver == null) return
        try {
            service.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
    }

    private fun update(profileName: String?) {
        // 通知模块的任何异常都不能冒泡出去
        try {
            updateInternal(profileName)
        } catch (t: Throwable) {
            VpnDebugLog.error("fluid", "update failed", t)
            Log.w("FluidCloud update failed: ${t.message}", t)
        }
    }

    private fun updateInternal(profileName: String?) {
        val now = Clash.queryTrafficNow()
        val total = Clash.queryTrafficTotal()

        val upload = now.trafficUpload()
        val download = now.trafficDownload()
        val downloadBytes = now.downloadBytes()
        val totalText = total.trafficTotal()
        val downloadShare = if (showTraffic) downloadShare(total) else NO_TRAFFIC

        val mode = try {
            Clash.queryTunnelState().mode
        } catch (_: Throwable) {
            null
        }
        val modeName = modeText(mode)
        val nameText = profileName ?: service.getString(R.string.fluid_cloud_no_profile)
        val title = if (showMode && modeName != null) "$modeName · $nameText" else nameText
        val speedText = service.getString(R.string.fluid_cloud_speed_text, upload, download)
        val contentText = if (showTraffic) speedText else service.getString(R.string.running)
        val nodeName = if (showNode) currentNodeName() else null
        val nodeText = nodeName?.let { service.getString(R.string.fluid_cloud_node_text, it) }
        val forwardedText = if (showTraffic) service.getString(R.string.fluid_cloud_forwarded, totalText) else null
        val subText = when {
            nodeText != null && forwardedText != null -> "$nodeText · $forwardedText"
            nodeText != null -> nodeText
            forwardedText != null -> forwardedText
            else -> ""
        }
        val shortText = if (showTraffic) shortSpeedText(downloadBytes) else null

        val clock = SystemClock.elapsedRealtime()
        val sinceLastPost = clock - lastNotify

        // 系统把通知回收 / 用户划掉后，下一次心跳前主动补发，避免流体云一直卡在旧内容
        val present = isFluidNotificationPresent()
        val missing = liveSupported && !present && sinceLastPost >= RECOVER_AFTER_MS
        var recover = false
        if (missing && clock - lastRecoverAttempt >= RECOVER_INTERVAL_MS) {
            lastRecoverAttempt = clock
            recover = true
        }

        val signature = "$title|$contentText|$subText|$shortText|${downloadShare / 10}"
        val changed = signature != lastSignature || recover

        // 内容没变就不重发（最多按心跳周期刷新一次）；内容变了也限制最高 2 秒一次
        if (!changed && sinceLastPost < HEARTBEAT_INTERVAL_MS) {
            return
        }
        if (changed && sinceLastPost < MIN_NOTIFY_INTERVAL_MS) {
            return
        }

        lastSignature = signature
        lastNotify = clock

        if (recover) {
            VpnDebugLog.log("fluid", "fluid notification not in system, re-posting")
        }

        if (liveSupported) {
            // 独立通知 id：不占用前台服务通知，系统收回流体云也不会停掉前台服务
            notificationManager.notify(
                R.id.nf_fluid_cloud,
                buildLiveNotification(title, contentText, subText, shortText, downloadShare, mode)
            )
        } else {
            notifyLegacy(title, contentText, upload, download, totalText, downloadShare, mode)
        }

        if (bridgeConfigured && !bridgeDisabled) {
            updateFluidCloud(title, contentText)
        }
    }

    private fun isFluidNotificationPresent(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true

        return try {
            val nm = service.getSystemService<NotificationManager>() ?: return true
            nm.activeNotifications.any { it.id == R.id.nf_fluid_cloud }
        } catch (_: Throwable) {
            true
        }
    }

    /**
     * 卡片上的规则 / 全局一键切换：在服务进程内直接改会话覆写并通知配置模块重载，
     * 不依赖应用进程存活；重载完成后下一轮刷新会读到新模式并更新卡片标题。
     */
    private fun toggleMode() {
        try {
            val override = Clash.queryOverride(Clash.OverrideSlot.Session)
            val current = override.mode ?: Clash.queryTunnelState().mode
            val target = if (current == TunnelState.Mode.Global) TunnelState.Mode.Rule else TunnelState.Mode.Global

            override.mode = target
            Clash.patchOverride(Clash.OverrideSlot.Session, override)
            service.sendOverrideChanged()

            // 让下一轮更新立即按新模式重发卡片
            lastSignature = ""

            VpnDebugLog.log("fluid", "mode toggled to $target")
        } catch (t: Throwable) {
            VpnDebugLog.error("fluid", "toggle mode failed", t)
            Log.w("FluidCloud toggle mode failed: ${t.message}", t)
        }
    }

    /**
     * 当前节点显示名：规则模式取第一个可选分组（通常是主 Selector），全局模式取 GLOBAL，
     * 返回该分组当前选中的节点标题；查询失败或未连接时返回 null。
     */
    private fun currentNodeName(): String? {
        val clock = SystemClock.elapsedRealtime()

        if (clock - lastNodeQuery < NODE_QUERY_INTERVAL_MS) {
            return cachedNodeName
        }

        lastNodeQuery = clock

        cachedNodeName = try {
            val groupName = Clash.queryGroupNames(true).ifEmpty { Clash.queryGroupNames(false) }.firstOrNull()

            if (groupName == null) {
                null
            } else {
                val group = Clash.queryGroup(groupName, ProxySort.Default)
                val current = group.now

                if (current.isBlank()) {
                    null
                } else {
                    group.proxies.firstOrNull { it.name == current }?.title?.takeIf { it.isNotBlank() } ?: current
                }
            }
        } catch (_: Throwable) {
            null
        }

        return cachedNodeName
    }

    private fun heartbeat(profileName: String?) {
        if (!VpnDebugLog.isEnabled()) return

        try {
            VpnDebugLog.log(
                "fluid",
                "heartbeat ${VpnDebugLog.processState(service)} screen=${if (screenOn) "on" else "off"} " +
                    "profile=$profileName cloudCreated=$cloudCreated bridgeDisabled=$bridgeDisabled"
            )
        } catch (_: Throwable) {
        }
    }

    /** 已转发流量里下载所占的千分比；还没有流量时为 [NO_TRAFFIC] */
    private fun downloadShare(total: Long): Int {
        val up = total.uploadBytes()
        val down = total.downloadBytes()
        val sum = up + down

        if (sum <= 0L)
            return NO_TRAFFIC

        return (down.toDouble() / sum * RATIO_LENGTH).toInt().coerceIn(0, RATIO_LENGTH)
    }

    // ===================== Android 16+ Live Updates（ColorOS 流体云主通道） =====================

    @RequiresApi(36)
    private fun buildLiveNotification(
        title: String,
        text: String,
        subText: String,
        shortText: String?,
        downloadShare: Int,
        mode: TunnelState.Mode?,
    ): Notification {
        val extras = Bundle().apply {
            // API 36.0 与 36.1+ 通用的提升请求方式（等价于 setRequestPromotedOngoing(true)）
            putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        }

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(service, R.drawable.ic_fluid_stop),
            service.getString(R.string.fluid_cloud_disconnect),
            stopPendingIntent
        ).build()

        val builder = Notification.Builder(service, LIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo_service)
            .addAction(stopAction)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setColorized(false)
            .setColor(accent)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .setDeleteIntent(deletePendingIntent)
            .addExtras(extras)

        if (modeAction) {
            builder.addAction(buildModeAction(mode))
        }
        if (showTraffic) {
            builder.setStyle(buildRatioStyle(downloadShare))
        }
        if (subText.isNotEmpty()) {
            builder.setSubText(subText)
        }
        if (shortText != null) {
            builder.setShortCriticalText(shortText)
        }

        return builder.build()
    }

    /**
     * 卡片里的进度条不表示进度，而是已转发流量的占比：主题色一段是下载，浅色一段是上传，左右两端是下载 / 上传图标。
     * 静态色块，不再用不确定进度条，流体云卡片里不会一直播放「加载中」动画；还没有流量时整条为浅色。
     */
    @RequiresApi(36)
    private fun buildRatioStyle(downloadShare: Int): Notification.ProgressStyle {
        val segments = ArrayList<Notification.ProgressStyle.Segment>(2)

        if (downloadShare > 0) {
            segments += Notification.ProgressStyle.Segment(downloadShare).setColor(accent)
        }
        if (downloadShare < RATIO_LENGTH) {
            val uploadLength = if (downloadShare < 0) RATIO_LENGTH else RATIO_LENGTH - downloadShare

            segments += Notification.ProgressStyle.Segment(uploadLength).setColor(accentLight)
        }

        return Notification.ProgressStyle()
            .setStyledByProgress(false)
            .setProgressSegments(segments)
            .setProgress(RATIO_LENGTH)
            .setProgressTrackerIcon(null)
            .setProgressStartIcon(Icon.createWithResource(service, R.drawable.ic_fluid_download).setTint(accent))
            .setProgressEndIcon(Icon.createWithResource(service, R.drawable.ic_fluid_upload).setTint(accent))
    }

    /**
     * 胶囊短文案，刻意做得极窄，避免把状态栏右侧的 VPN 等图标挤出屏幕：
     *  - 速度为 0（不足 1 KiB/s）：显示「0KB/S」（5 个字符，固定宽度上限）
     *  - 有速度时只显示「数字 + 单位」，不带「/s」：1.2M、12M、123M、1.0G……
     *    数字最多三位（满 999.5 自动进位换单位：999K → 1.0M，999M → 1.0G），
     *    整条最长 4 个字符，比 0KB/S 还窄一档，三位数速度也不会顶到旁边的图标。
     */
    private fun shortSpeedText(downloadBytes: Long): String {
        if (downloadBytes < 1024L) {
            return service.getString(R.string.fluid_cloud_short_idle)
        }

        var value = downloadBytes.toDouble() / 1024.0 // KiB
        var unit = 0

        while (value >= 1024.0 && unit < SPEED_UNITS.size - 1) {
            value /= 1024.0
            unit++
        }

        var text = formatCompactNumber(value)

        // 四舍五入后变成 1000（例如 999.6K）时进位到下一个单位，保证数字不超过三位
        if (text.length >= 4 && unit < SPEED_UNITS.size - 1) {
            unit++
            text = formatCompactNumber(value / 1024.0)
        }

        return text + SPEED_UNITS[unit]
    }

    /** 三位以内：>=100 取整（100-999）、>=10 取整（10-99）、其余一位小数（1.0-9.9） */
    private fun formatCompactNumber(value: Double): String {
        return when {
            value >= 9.95 -> String.format(Locale.US, "%.0f", value)
            else -> String.format(Locale.US, "%.1f", value)
        }
    }

    private fun modeText(mode: TunnelState.Mode?): String? = when (mode) {
        TunnelState.Mode.Rule -> service.getString(R.string.fluid_cloud_mode_rule)
        TunnelState.Mode.Global -> service.getString(R.string.fluid_cloud_mode_global)
        TunnelState.Mode.Direct -> service.getString(R.string.fluid_cloud_mode_direct)
        TunnelState.Mode.Script -> service.getString(R.string.fluid_cloud_mode_script)
        null -> null
    }

    /** 「规则 / 全局」一键切换：按钮文案显示会切到的目标模式 */
    private fun modeActionLabel(mode: TunnelState.Mode?): String {
        val toGlobal = mode != TunnelState.Mode.Global

        return service.getString(
            if (toGlobal) R.string.fluid_cloud_mode_action_to_global else R.string.fluid_cloud_mode_action_to_rule
        )
    }

    private fun buildModeAction(mode: TunnelState.Mode?): Notification.Action {
        return Notification.Action.Builder(
            Icon.createWithResource(service, R.drawable.ic_fluid_switch),
            modeActionLabel(mode),
            modeTogglePendingIntent
        ).build()
    }

    // ===================== Android 15 及以下：玻璃卡片通知兜底 =====================

    private fun notifyLegacy(
        title: String,
        contentText: String,
        upload: String,
        download: String,
        totalText: String,
        downloadShare: Int,
        mode: TunnelState.Mode?,
    ) {
        val detail = if (showTraffic)
            "↑ $upload/s · " + service.getString(R.string.fluid_cloud_forwarded, totalText)
        else
            service.getString(R.string.running)

        // 收起：左边配置名 + 上传 / 累计，右边突出下载速率（与胶囊一致）
        val compact = RemoteViews(service.packageName, R.layout.notification_fluid_cloud).apply {
            setTextColor(R.id.fluid_dot, accentOnDark)
            setTextViewText(R.id.fluid_title, title)
            setTextViewText(R.id.fluid_detail, detail)
            setViewVisibility(R.id.fluid_speed_box, if (showTraffic) View.VISIBLE else View.GONE)
            setTextViewText(R.id.fluid_speed, "$download/s")
        }

        val builder = NotificationCompat.Builder(service, StaticNotificationModule.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_logo_service)
            .setOngoing(true)
            .setColor(accent)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(contentPendingIntent)
            .setContentTitle(title)
            .setContentText(contentText)
            .setDeleteIntent(deletePendingIntent)
            .addAction(R.drawable.ic_fluid_stop, service.getString(R.string.fluid_cloud_disconnect), stopPendingIntent)
            .apply {
                if (modeAction) addAction(R.drawable.ic_fluid_switch, modeActionLabel(mode), modeTogglePendingIntent)
            }
            .setCustomContentView(compact)

        // 展开卡只有上传 / 下载 / 占比 / 累计流量，「显示流量」关闭时不提供展开卡
        if (showTraffic) {
            val expanded = RemoteViews(service.packageName, R.layout.notification_fluid_cloud_expanded).apply {
                setTextColor(R.id.fluid_dot, accentOnDark)
                setTextViewText(R.id.fluid_title, title)
                setTextViewText(R.id.fluid_download, "$download/s")
                setTextViewText(R.id.fluid_upload, "$upload/s")
                setTextViewText(R.id.fluid_total, service.getString(R.string.fluid_cloud_total, totalText))

                // 占比条：ImageView 的 clip 前景按 level 裁出下载占比，底槽代表上传；颜色用 ColorFilter 跟随主题色
                setInt(R.id.fluid_ratio, "setColorFilter", accentOnDark)
                setInt(R.id.fluid_ratio, "setImageLevel", downloadShare.coerceAtLeast(0) * (MAX_LEVEL / RATIO_LENGTH))
            }

            builder.setCustomBigContentView(expanded)
        }

        notificationManager.notify(R.id.nf_fluid_cloud, builder.build())
    }

    // ===================== OPPO 意图共享（可选，被拒绝或连续失败后停用） =====================

    private fun updateFluidCloud(title: String, content: String) {
        if (!bridge.isAvailable()) return

        val now = SystemClock.elapsedRealtime()

        if (!cloudCreated) {
            if (lastCloudAttempt != 0L && now - lastCloudAttempt < CREATE_RETRY_INTERVAL_MS) return

            lastCloudAttempt = now

            val result = bridge.share(buildIntent(OplusFluidCloudBridge.ACTION_CREATE, title, content))

            if (result?.code == 0) {
                cloudCreated = true
                bridgeFailures = 0
                lastCloudUpdate = now
                Log.i("FluidCloud intent card created (entity=$entityId)")
            } else {
                onBridgeFailure(result)
            }

            return
        }

        if (now - lastCloudUpdate < UPDATE_INTERVAL_MS) return

        lastCloudUpdate = now

        val result = bridge.share(buildIntent(OplusFluidCloudBridge.ACTION_UPDATE, title, content))

        if (result?.code == 0) {
            bridgeFailures = 0
        } else {
            // 卡片可能已被系统回收：下一次刷新时重新创建
            cloudCreated = false
            lastCloudAttempt = 0L
            onBridgeFailure(result)
        }
    }

    /**
     * 拒绝码（无权限 / 未在白名单）立即停用；无响应或其他错误码连续 [MAX_BRIDGE_FAILURES] 次后停用。
     * 停用只针对本次连接，下次连接重新尝试。
     */
    private fun onBridgeFailure(result: OplusFluidCloudBridge.ShareResult?) {
        bridgeFailures += 1

        val rejected = result != null && result.code in PERMANENT_REJECT_CODES

        if (rejected || bridgeFailures >= MAX_BRIDGE_FAILURES) {
            bridgeDisabled = true
            Log.i("FluidCloud intent sharing disabled (code=${result?.code}, failures=$bridgeFailures); Live Updates only")
        }
    }

    private fun endFluidCloud() {
        if (!cloudCreated) return

        cloudCreated = false

        bridge.share(buildIntent(OplusFluidCloudBridge.ACTION_END, "", ""))

        Log.i("FluidCloud intent card ended (entity=$entityId)")
    }

    private fun buildIntent(actionStatus: Int, title: String, content: String) =
        FluidCloudIntentBuilder.build(
            intentName = intentName,
            entityName = entityName,
            entityId = entityId,
            fluidCloudServiceId = fluidCloudServiceId,
            launcherServiceId = launcherServiceId,
            actionStatus = actionStatus,
            title = title,
            content = content,
            milestone = milestone,
        )

    companion object {
        const val LIVE_CHANNEL_ID = "fluid_cloud_live"

        /** 本地常量：Android 16 平台以 extra 方式请求提升（compileSdk 36 下无公开常量） */
        private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"

        /** 「原版配色」或尚未打开过界面时的默认蓝 */
        private const val DEFAULT_ACCENT_COLOR = 0xFF2B7BFF.toInt()

        /** 占比按千分比算，ProgressStyle 的总长度也取这个值 */
        private const val RATIO_LENGTH = 1000
        private const val NO_TRAFFIC = -1

        /** ClipDrawable 的满级 */
        private const val MAX_LEVEL = 10000


        private const val HEARTBEAT_INTERVAL_MS = 15_000L
        private const val MIN_NOTIFY_INTERVAL_MS = 2_000L
        private const val UPDATE_INTERVAL_MS = 10_000L
        private const val CREATE_RETRY_INTERVAL_MS = 30_000L
        private const val MAX_BRIDGE_FAILURES = 3

        /** 当前节点名称的重查间隔 */
        private const val NODE_QUERY_INTERVAL_MS = 2_000L

        /** 上一次发布后超过这个时间仍查不到通知，才认定是被系统回收了 */
        private const val RECOVER_AFTER_MS = 8_000L

        /** 两次补发之间至少间隔 */
        private const val RECOVER_INTERVAL_MS = 10_000L

        /** 每多少秒写一次心跳（诊断日志） */
        private const val HEARTBEAT_TICKS = 15

        /** 意图共享明确拒绝（应用无权限 / 未完成白名单等），重试没有意义 */
        private val PERMANENT_REJECT_CODES = setOf(10101001, 10101002, 10103005)

        private fun createNotificationChannel(service: Service) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

            val channel = NotificationChannel(
                LIVE_CHANNEL_ID,
                service.getString(R.string.fluid_cloud_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = service.getString(R.string.fluid_cloud_channel_desc)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }

            service.getSystemService<NotificationManager>()?.createNotificationChannel(channel)
        }
    }
}
