package com.github.kr328.clash.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.widget.ImageViewCompat
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.core.util.downloadBytes
import com.github.kr328.clash.core.util.trafficDownload
import com.github.kr328.clash.core.util.trafficTotal
import com.github.kr328.clash.core.util.trafficUpload
import com.github.kr328.clash.core.util.uploadBytes
import com.github.kr328.clash.design.databinding.DesignAboutBinding
import com.github.kr328.clash.design.databinding.DesignMainBinding
import com.github.kr328.clash.design.dialog.showCardOrderDialog
import com.github.kr328.clash.design.model.HomeCard
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.theme.HomeTheme
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.design.util.format
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.resolveThemedColor
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.design.util.toBytesString
import com.github.kr328.clash.service.model.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Date
import java.util.concurrent.TimeUnit

class MainDesign(context: Context) : Design<MainDesign.Request>(context) {
    enum class Request {
        ToggleStatus,
        OpenProxy,
        OpenProfiles,
        OpenProviders,
        OpenLogs,
        OpenSettings,
        OpenHelp,
        OpenAbout,
        SwitchRuleMode,
        SwitchGlobalMode,
        SwitchDirectMode,
        RefreshLatency,
        RefreshIp,
        OptimizeNode,
        UpdateSubscription,
    }

    private data class IpResult(val ip: String, val detail: String)

    /** 主页「当前节点」卡片显示的数据 */
    data class NodeInfo(
        val group: String,
        val name: String,
        val title: String,
        val delay: Int,
    )

    private val binding = DesignMainBinding
        .inflate(context.layoutInflater, context.root, false)

    private val colorPrimary =
        context.resolveThemedColor(com.google.android.material.R.attr.colorPrimary)

    // 「已停止」的配色就是布局里写的那一套，切回去时直接还原
    private val stoppedTitleColors = binding.statusTitle.textColors
    private val stoppedSummaryColors = binding.statusSummary.textColors
    private val stoppedPowerTint = ImageViewCompat.getImageTintList(binding.statusPower)

    private val latencyErrorColor = ContextCompat.getColor(context, R.color.color_error)

    private val uiStore = UiStore(context)
    private val colorSurface =
        context.resolveThemedColor(com.google.android.material.R.attr.colorSurface)

    private var statusStyle: Boolean? = null

    // ---- 主页外观（壁纸 / 卡片透明度 / AMOLED / 卡片显示开关），由 applyAppearance() 从 UiStore 刷新 ----
    private var showSpeedCard = true
    private var showModeTrafficCard = true
    private var showNodeCard = true
    private var showSubscriptionCard = true
    private var showIpCard = true
    private var showLatencyCard = true
    private var hasSubscription = false
    private var wallpaperActive = false
    private var amoledActive = false
    private var cardAlphaPercent = 100
    private var wallpaperSignature = ""
    private var appliedCardOrder = ""

    /** 当前是否已连接（延迟测试 / IP 查询只在连接后进行） */
    private var connected = false

    private var latencyRunning = false
    private var latencyToken = 0

    private var ipRunning = false
    private var ipToken = 0

    /** 当前激活的配置（订阅卡片用） */
    private var activeProfile: Profile? = null
    private var subscriptionUpdating = false

    /** 主页当前节点卡片 */
    private var nodeInfo: NodeInfo? = null
    private var nodeOptimizing = false
    private var nodeOptimizeBest = 0

    private val latencyTargets = listOf(
        "Google" to "https://www.google.com/generate_204",
        "GitHub" to "https://github.com",
        "YouTube" to "https://www.youtube.com/generate_204",
        "X" to "https://x.com",
    )

    private val ipEndpoints = listOf(
        "https://ipinfo.io/json",
        "https://api.ip.sb/geoip",
        "https://api.ipify.org?format=json",
    )

    private val latencyRows: List<TextView>
        get() = listOf(
            binding.latencyGoogle,
            binding.latencyGithub,
            binding.latencyYoutube,
            binding.latencyX,
        )

    override val root: View
        get() = binding.root

    suspend fun setProfile(profile: Profile?) {
        withContext(Dispatchers.Main) {
            binding.profileName = profile?.name
            activeProfile = profile
            renderSubscription()
        }
    }

    suspend fun setClashRunning(running: Boolean) {
        withContext(Dispatchers.Main) {
            if (!running) {
                binding.speedChart.clear()
            }

            val wasConnected = connected
            connected = running

            binding.clashRunning = running

            applyStatusStyle(running)
            updateCardVisibility()

            // 延迟测试和 IP 查询只在连接后自动进行；断开时把结果清空
            if (running && !wasConnected) {
                runLatencyTest()
                runIpLookup()
            } else if (!running && wasConnected) {
                resetLatency()
                resetIp()

                nodeOptimizing = false
                nodeInfo = null
            }

            if (wasConnected != running) {
                if (nodeOptimizing) {
                    nodeOptimizing = false
                }
                renderNode()
            }
        }
    }

    /** @param now 当前速率（上传/下载打包的 Traffic） @param total 已转发总量 */
    suspend fun setTraffic(now: Long, total: Long) {
        withContext(Dispatchers.Main) {
            binding.uploadSpeed = context.getString(R.string.format_traffic_speed, now.trafficUpload())
            binding.downloadSpeed = context.getString(R.string.format_traffic_speed, now.trafficDownload())
            binding.forwarded = total.trafficTotal()
            binding.uploadTotal = context.getString(R.string.format_traffic_upload, total.trafficUpload())
            binding.downloadTotal = context.getString(R.string.format_traffic_download, total.trafficDownload())

            binding.speedChart.push(now.uploadBytes(), now.downloadBytes())
            binding.trafficRatio.setValues(total.uploadBytes(), total.downloadBytes())
        }
    }

    suspend fun setMode(mode: TunnelState.Mode) {
        withContext(Dispatchers.Main) {
            binding.tunnelMode = mode
            binding.mode = when (mode) {
                TunnelState.Mode.Direct -> context.getString(R.string.direct_mode)
                TunnelState.Mode.Global -> context.getString(R.string.global_mode)
                TunnelState.Mode.Rule -> context.getString(R.string.rule_mode)
                else -> context.getString(R.string.rule_mode)
            }
        }
    }

    suspend fun setHasProviders(has: Boolean) {
        withContext(Dispatchers.Main) {
            binding.hasProviders = has
        }
    }

    suspend fun showAbout(versionName: String) {
        withContext(Dispatchers.Main) {
            val binding = DesignAboutBinding.inflate(context.layoutInflater).apply {
                this.versionName = versionName
            }

            AlertDialog.Builder(context)
                .setView(binding.root)
                .show()
        }
    }

    private fun applyStatusStyle(running: Boolean) {
        if (statusStyle == running)
            return

        statusStyle = running

        if (running) {
            val white = ColorStateList.valueOf(Color.WHITE)

            binding.statusCard.background = createRunningBackground()
            binding.statusTitle.setTextColor(white)
            binding.statusSummary.setTextColor(ColorUtils.setAlphaComponent(Color.WHITE, 0xD9))
            binding.statusPower.setBackgroundResource(R.drawable.bg_dashboard_chip)
            ImageViewCompat.setImageTintList(binding.statusPower, white)
        } else {
            binding.statusCard.background = cardBackground(clickable = true)
            binding.statusTitle.setTextColor(stoppedTitleColors)
            binding.statusSummary.setTextColor(stoppedSummaryColors)
            binding.statusPower.setBackgroundResource(R.drawable.bg_dashboard_icon)
            ImageViewCompat.setImageTintList(binding.statusPower, stoppedPowerTint)
        }
    }

    // 运行中的状态卡：主题色斜向渐变，右上角叠一团柔和高光，按压水波纹按卡片圆角裁切
    private fun createRunningBackground(): Drawable {
        val radius = context.resources.getDimension(R.dimen.dashboard_card_radius)
        val density = context.resources.displayMetrics.density

        val alpha = currentCardAlpha()
        val base = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ColorUtils.setAlphaComponent(colorPrimary, alpha),
                ColorUtils.setAlphaComponent(
                    ColorUtils.blendARGB(colorPrimary, Color.WHITE, 0.24f), alpha
                ),
            ),
        )
        base.cornerRadius = radius

        val glow = GradientDrawable()
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT)
        glow.setGradientRadius(220f * density)
        glow.setGradientCenter(0.92f, 0.08f)
        glow.setColors(intArrayOf(0x47FFFFFF, 0x00FFFFFF))
        glow.cornerRadius = radius

        return RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            LayerDrawable(arrayOf<Drawable>(base, glow)),
            null,
        )
    }

    init {
        binding.self = this

        // 卡片里的行用的是直角水波纹，统一按卡片圆角裁掉
        listOf(
            binding.statusCard,
            binding.speedCard,
            binding.modeCard,
            binding.trafficCard,
            binding.entryCard,
            binding.moreCard,
            binding.nodeCard,
            binding.subscriptionCard,
        ).forEach { it.clipToOutline = true }

        binding.uploadSpeed = context.getString(R.string.format_traffic_speed, 0L.trafficUpload())
        binding.downloadSpeed = context.getString(R.string.format_traffic_speed, 0L.trafficDownload())
        binding.forwarded = 0L.trafficTotal()
        binding.uploadTotal = context.getString(R.string.format_traffic_upload, 0L.trafficUpload())
        binding.downloadTotal = context.getString(R.string.format_traffic_download, 0L.trafficDownload())

        applyStatusStyle(false)
        applyCardBackgrounds()
        updateCardVisibility()

        binding.latencyRefresh.setOnClickListener {
            request(Request.RefreshLatency)
        }

        binding.ipRefresh.setOnClickListener {
            request(Request.RefreshIp)
        }

        binding.nodeOptimize.setOnClickListener {
            request(Request.OptimizeNode)
        }

        binding.subUpdate.setOnClickListener {
            if (!subscriptionUpdating) {
                request(Request.UpdateSubscription)
            }
        }

        applyCardOrder()
        installCardLongPress()
    }

    // ===================== 主页卡片顺序（长按卡片或设置里拖动调整） =====================

    private fun cardViews(): Map<HomeCard, View> = mapOf(
        HomeCard.Speed to binding.speedCard,
        HomeCard.Node to binding.nodeCard,
        HomeCard.ModeTraffic to binding.modeTrafficRow,
        HomeCard.Subscription to binding.subscriptionCard,
        HomeCard.Entry to binding.entryCard,
        HomeCard.More to binding.moreCard,
        HomeCard.Ip to binding.ipCard,
        HomeCard.Latency to binding.latencyCard,
    )

    private fun applyCardOrder() {
        val order = HomeCard.parse(uiStore.homeCardOrder)
        val encoded = HomeCard.encode(order)

        if (encoded == appliedCardOrder) return

        appliedCardOrder = encoded
        reorderViews(order)
    }

    /** 按给定顺序重新排列 dashboard_content 里的卡片（header 与状态卡固定在前两位） */
    private fun reorderViews(order: List<HomeCard>) {
        val container = binding.dashboardContent
        val views = cardViews()
        val transition = container.layoutTransition

        // 重排时先关掉布局动画，避免全部卡片一起淡出淡入
        container.layoutTransition = null

        try {
            views.values.forEach { container.removeView(it) }

            order.forEachIndexed { index, card ->
                views[card]?.let { view ->
                    container.addView(view, (2 + index).coerceAtMost(container.childCount))
                }
            }
        } finally {
            container.layoutTransition = transition
        }
    }

    private fun installCardLongPress() {
        val listener = View.OnLongClickListener {
            openCardOrderDialog()
            true
        }

        cardViews().values.forEach { it.setOnLongClickListener(listener) }

        // 入口卡片里的每一行本身是可点击的，长按也交给卡片排序
        listOf(binding.entryCard, binding.moreCard).forEach { card ->
            for (i in 0 until card.childCount) {
                card.getChildAt(i).setOnLongClickListener(listener)
            }
        }
    }

    private fun openCardOrderDialog() {
        showCardOrderDialog(
            context,
            HomeCard.parse(uiStore.homeCardOrder)
        ) { order ->
            uiStore.homeCardOrder = HomeCard.encode(order)
            applyCardOrder()
        }
    }

    // ===================== 订阅信息卡片 =====================

    private fun renderSubscription() {
        val profile = activeProfile
        val isSubscription = profile != null && profile.type == Profile.Type.Url
        val used = (profile?.upload ?: 0L).coerceAtLeast(0L) + (profile?.download ?: 0L).coerceAtLeast(0L)
        val total = (profile?.total ?: 0L).coerceAtLeast(0L)
        val expire = profile?.expire ?: 0L

        val visible = isSubscription && (total > 0L || expire > 0L || used > 0L)
        hasSubscription = visible
        updateCardVisibility()

        if (!visible) {
            return
        }

        if (total > 0L) {
            val remaining = (total - used).coerceAtLeast(0L)

            binding.subRemaining.text = context.getString(R.string.dashboard_sub_remaining, remaining.toBytesString())
            binding.subDetail.text = context.getString(R.string.dashboard_sub_used, used.toBytesString(), total.toBytesString())
            binding.subDetail.visibility = View.VISIBLE
            binding.subBar.visibility = View.VISIBLE
            // 第一段（左侧中性色）为剩余，第二段（右侧主题色）为已用
            binding.subBar.setValues(remaining, used)
        } else {
            binding.subRemaining.text = context.getString(R.string.dashboard_sub_used_only, used.toBytesString())
            binding.subDetail.visibility = View.GONE
            binding.subBar.visibility = View.GONE
        }

        binding.subExpire.visibility = View.VISIBLE
        if (expire > 0L) {
            val now = System.currentTimeMillis()
            val date = Date(expire).format(context, includeTime = false)

            if (expire <= now) {
                binding.subExpire.text = context.getString(R.string.dashboard_sub_expired, date)
                binding.subExpire.setTextColor(latencyErrorColor)
            } else {
                val days = (expire - now + DAY_MS - 1) / DAY_MS

                binding.subExpire.text = context.getString(R.string.dashboard_sub_expire, date, days)

                if (days <= 7) {
                    binding.subExpire.setTextColor(latencyErrorColor)
                } else {
                    binding.subExpire.setTextColor(stoppedSummaryColors)
                }
            }
        } else {
            binding.subExpire.text = context.getString(R.string.dashboard_sub_expire_never)
            binding.subExpire.setTextColor(stoppedSummaryColors)
        }

        binding.subUpdate.isEnabled = !subscriptionUpdating
        binding.subUpdate.alpha = if (subscriptionUpdating) 0.4f else 1f
    }

    /** @return 调用前是否正处于更新状态 */
    suspend fun setSubscriptionUpdating(updating: Boolean): Boolean = withContext(Dispatchers.Main) {
        val was = subscriptionUpdating

        subscriptionUpdating = updating
        renderSubscription()

        was
    }

    // ===================== 主页外观（壁纸 / 透明度 / 卡片显示） =====================

    /** 从 UiStore 重新读取外观设置并应用到主页；在主界面每次 onStart 时调用 */
    suspend fun applyAppearance() {
        val store = uiStore
        val wallpaperOn = store.homeWallpaperEnabled && HomeTheme.hasWallpaper(context)
        val blur = store.homeWallpaperBlur.coerceIn(0, 30)
        val dim = store.homeWallpaperDim.coerceIn(0, 80)
        val night = HomeTheme.isNight(context)
        val amoled = store.amoledBlack && night
        val alpha = if (wallpaperOn) {
            (if (night) store.homeCardAlphaDark else store.homeCardAlphaLight).coerceIn(30, 100)
        } else {
            100
        }

        val file = HomeTheme.wallpaperFile(context)
        val signature = "${file.lastModified()}|${file.length()}|$blur"

        val bitmap = if (wallpaperOn && signature != wallpaperSignature) {
            withContext(Dispatchers.IO) { decodeWallpaperBitmap(file, blur) }
        } else {
            null
        }

        withContext(Dispatchers.Main) {
            showSpeedCard = store.homeShowSpeed
            showModeTrafficCard = store.homeShowModeTraffic
            showNodeCard = store.homeShowNode
            showSubscriptionCard = store.homeShowSubscription
            showIpCard = store.homeShowIp
            showLatencyCard = store.homeShowLatency

            wallpaperActive = wallpaperOn
            amoledActive = amoled
            cardAlphaPercent = alpha

            if (wallpaperOn) {
                if (bitmap != null) {
                    binding.wallpaperView.setImageBitmap(bitmap)
                    wallpaperSignature = signature
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    applyWallpaperBlur(blur)
                }
                binding.wallpaperView.visibility = View.VISIBLE
                binding.wallpaperDim.visibility = View.VISIBLE
                binding.wallpaperDim.alpha = dim / 100f
            } else {
                binding.wallpaperView.visibility = View.GONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    clearWallpaperBlur()
                }
                binding.wallpaperView.setImageDrawable(null)
                binding.wallpaperDim.visibility = View.GONE
                wallpaperSignature = ""
            }

            applyCardOrder()
            statusStyle = null
            applyStatusStyle(connected)
            applyCardBackgrounds()
            updateCardVisibility()
            renderNode()
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun applyWallpaperBlur(blurDp: Int) {
        val radius = blurDp * context.resources.displayMetrics.density

        if (blurDp > 0 && radius > 0f) {
            binding.wallpaperView.setRenderEffect(
                RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            )
        } else {
            binding.wallpaperView.setRenderEffect(null)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun clearWallpaperBlur() {
        binding.wallpaperView.setRenderEffect(null)
    }

    /** 解码壁纸并按需降采样；Android 11 及以下没有 RenderEffect，用低分辨率解码模拟模糊 */
    private fun decodeWallpaperBitmap(file: File, blurDp: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }

            BitmapFactory.decodeFile(file.absolutePath, bounds)

            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var target = 1600

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && blurDp > 0) {
                target = (1600 / (1 + blurDp / 4)).coerceAtLeast(240)
            }

            val maxDimension = maxOf(bounds.outWidth, bounds.outHeight)
            val sample = (maxDimension / target).coerceAtLeast(1)

            BitmapFactory.decodeFile(
                file.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun currentCardAlpha(): Int {
        return if (wallpaperActive) (cardAlphaPercent * 255 / 100).coerceIn(0, 255) else 255
    }

    private fun cardBackground(clickable: Boolean): Drawable {
        val radius = context.resources.getDimension(R.dimen.dashboard_card_radius)
        val baseColor = if (amoledActive && !wallpaperActive) Color.BLACK else colorSurface
        val fill = ColorUtils.setAlphaComponent(baseColor, currentCardAlpha())

        val shape = GradientDrawable().apply {
            setShape(GradientDrawable.RECTANGLE)
            cornerRadius = radius
            setColor(fill)

            if (amoledActive || (wallpaperActive && cardAlphaPercent < 100)) {
                val strokeWidth = (context.resources.displayMetrics.density).toInt().coerceAtLeast(1)

                setStroke(strokeWidth, 0x1AFFFFFF)
            }
        }

        if (!clickable) return shape

        val mask = GradientDrawable().apply {
            setShape(GradientDrawable.RECTANGLE)
            cornerRadius = radius
            setColor(Color.WHITE)
        }

        return RippleDrawable(
            ColorStateList.valueOf(ColorUtils.setAlphaComponent(colorPrimary, 0x33)),
            shape,
            mask,
        )
    }

    private fun applyCardBackgrounds() {
        listOf(
            binding.speedCard,
            binding.modeCard,
            binding.trafficCard,
            binding.entryCard,
            binding.moreCard,
            binding.ipCard,
            binding.latencyCard,
        ).forEach { it.background = cardBackground(clickable = false) }

        listOf(
            binding.nodeCard,
            binding.subscriptionCard,
        ).forEach { it.background = cardBackground(clickable = true) }
    }

    private fun updateCardVisibility() {
        binding.speedCard.visibility = if (connected && showSpeedCard) View.VISIBLE else View.GONE
        binding.modeTrafficRow.visibility = if (connected && showModeTrafficCard) View.VISIBLE else View.GONE
        binding.nodeCard.visibility = if (connected && showNodeCard && nodeInfo != null) View.VISIBLE else View.GONE
        binding.subscriptionCard.visibility = if (showSubscriptionCard && hasSubscription) View.VISIBLE else View.GONE
        binding.ipCard.visibility = if (connected && showIpCard) View.VISIBLE else View.GONE
        binding.latencyCard.visibility = if (connected && showLatencyCard) View.VISIBLE else View.GONE

    }

    // ===================== 当前节点卡片 =====================

    suspend fun setNodeInfo(info: NodeInfo?) {
        withContext(Dispatchers.Main) {
            nodeInfo = info
            renderNode()
        }
    }

    private fun renderNode() {
        val info = nodeInfo

        updateCardVisibility()

        if (info != null) {
            binding.nodeName.text = info.title
        } else {
            binding.nodeName.text = placeholder()
        }

        if (nodeOptimizing) {
            binding.nodeDetail.text = if (nodeOptimizeBest > 0) {
                context.getString(R.string.dashboard_node_optimizing_best, nodeOptimizeBest)
            } else {
                context.getString(R.string.dashboard_node_optimizing)
            }
        } else if (info != null) {
            binding.nodeDetail.text = if (info.delay in 1..Short.MAX_VALUE) {
                context.getString(R.string.dashboard_node_detail, info.group, info.delay)
            } else {
                info.group
            }
        } else {
            binding.nodeDetail.text = ""
        }

        binding.nodeOptimize.isEnabled = !nodeOptimizing
        binding.nodeOptimize.alpha = if (nodeOptimizing) 0.4f else 1f
    }

    /** 开始「测速并切最快」：已在测速或未连接时返回 false */
    suspend fun startNodeOptimize(): Boolean = withContext(Dispatchers.Main) {
        if (!connected || nodeOptimizing) {
            false
        } else {
            nodeOptimizing = true
            nodeOptimizeBest = 0
            renderNode()
            true
        }
    }

    /** 测速过程中实时显示当前测到的最快延迟 */
    suspend fun updateNodeOptimizeBest(delay: Int) {
        withContext(Dispatchers.Main) {
            if (!nodeOptimizing) return@withContext
            nodeOptimizeBest = delay
            renderNode()
        }
    }

    /** 结束「测速并切最快」并提示结果；result 为 null 表示失败 */
    suspend fun finishNodeOptimize(result: NodeInfo?) {
        withContext(Dispatchers.Main) {
            nodeOptimizing = false

            if (result != null) {
                nodeInfo = result
            }

            renderNode()
        }

        if (result != null) {
            showToast(
                context.getString(R.string.dashboard_node_optimized, result.title, result.delay),
                ToastDuration.Short
            )
        } else {
            showToast(R.string.dashboard_node_optimize_failed, ToastDuration.Short)
        }
    }

    private fun placeholder(): String = context.getString(R.string.dashboard_value_placeholder)

    private fun resetLatency() {
        latencyToken++
        latencyRunning = false

        latencyRows.forEach { v ->
            v.text = placeholder()
            v.setTextColor(stoppedSummaryColors)
        }

        binding.latencyRefresh.isEnabled = true
        binding.latencyRefresh.alpha = 1f
    }

    private fun resetIp() {
        ipToken++
        ipRunning = false

        binding.ipValue.text = placeholder()
        binding.ipValue.setTextColor(stoppedTitleColors)
        binding.ipDetail.visibility = View.GONE

        binding.ipRefresh.isEnabled = true
        binding.ipRefresh.alpha = 1f
    }

    /**
     * 测试 Google / GitHub / YouTube / X 的连通性延迟，只在已连接时进行。
     * 结果在后台线程并发探测，回到主线程按全局主题色显示（毫秒 / 超时 / 失败）。
     */
    fun runLatencyTest() {
        if (!connected || latencyRunning) return

        latencyRunning = true

        val token = ++latencyToken
        val rows = latencyRows

        launch {
            // 刚连上时 VPN 还在建立，稍等片刻再探测
            delay(TEST_DELAY_MS)

            withContext(Dispatchers.Main) {
                if (token != latencyToken) return@withContext

                rows.forEach { v ->
                    v.text = context.getString(R.string.dashboard_latency_testing)
                    v.setTextColor(stoppedSummaryColors)
                }
                binding.latencyRefresh.isEnabled = false
                binding.latencyRefresh.alpha = 0.4f
            }

            // 每个目标独立探测，谁先回来先刷新谁（不再等最慢的那个）
            coroutineScope {
                latencyTargets.forEachIndexed { index, (_, url) ->
                    launch(Dispatchers.IO) {
                        val ms = probeLatency(url)

                        withContext(Dispatchers.Main) {
                            if (token != latencyToken) return@withContext

                            val v = rows[index]

                            when (ms) {
                                -1L -> {
                                    v.text = context.getString(R.string.dashboard_latency_timeout)
                                    v.setTextColor(latencyErrorColor)
                                }
                                -2L -> {
                                    v.text = context.getString(R.string.dashboard_latency_failed)
                                    v.setTextColor(latencyErrorColor)
                                }
                                else -> {
                                    v.text = context.getString(R.string.dashboard_latency_ms, ms)
                                    v.setTextColor(stoppedTitleColors)
                                }
                            }
                        }
                    }
                }
            }

            withContext(Dispatchers.Main) {
                if (token != latencyToken) return@withContext

                binding.latencyRefresh.isEnabled = true
                binding.latencyRefresh.alpha = 1f
                latencyRunning = false
            }
        }
    }

    /**
     * 查询当前出口 IP（以及可选的地区信息），只在已连接时进行。
     * 依次尝试多个公开接口，任一成功即显示。
     */
    fun runIpLookup() {
        if (!connected || ipRunning) return

        ipRunning = true

        val token = ++ipToken

        launch {
            delay(TEST_DELAY_MS)

            withContext(Dispatchers.Main) {
                if (token != ipToken) return@withContext

                binding.ipValue.text = context.getString(R.string.dashboard_ip_loading)
                binding.ipValue.setTextColor(stoppedSummaryColors)
                binding.ipDetail.visibility = View.GONE
                binding.ipRefresh.isEnabled = false
                binding.ipRefresh.alpha = 0.4f
            }

            val result = withContext(Dispatchers.IO) { lookupIp() }

            withContext(Dispatchers.Main) {
                if (token != ipToken) return@withContext

                if (result != null) {
                    binding.ipValue.text = result.ip
                    binding.ipValue.setTextColor(stoppedTitleColors)

                    if (result.detail.isNotEmpty()) {
                        binding.ipDetail.text = result.detail
                        binding.ipDetail.visibility = View.VISIBLE
                    } else {
                        binding.ipDetail.visibility = View.GONE
                    }
                } else {
                    binding.ipValue.text = context.getString(R.string.dashboard_ip_failed)
                    binding.ipValue.setTextColor(latencyErrorColor)
                    binding.ipDetail.visibility = View.GONE
                }

                binding.ipRefresh.isEnabled = true
                binding.ipRefresh.alpha = 1f
                ipRunning = false
            }
        }
    }

    /** 返回毫秒；-1 超时；-2 失败 */
    private fun probeLatency(url: String): Long {
        val start = System.nanoTime()
        var connection: HttpURLConnection? = null

        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                instanceFollowRedirects = false
                requestMethod = "GET"
                useCaches = false
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) ClashMetaForColorOS")
            }

            val code = connection.responseCode
            if (code in 200..399) {
                ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(1L)
            } else {
                -2L
            }
        } catch (_: SocketTimeoutException) {
            -1L
        } catch (_: Throwable) {
            -2L
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    /** 依次请求 IP 接口，返回 IP 与地区信息；全部失败返回 null */
    private fun lookupIp(): IpResult? {
        for (endpoint in ipEndpoints) {
            val body = fetchText(endpoint) ?: continue

            try {
                val json = JSONObject(body)
                val ip = json.optString("ip").trim()
                if (ip.isEmpty()) continue

                val parts = listOf(
                    json.optString("country"),
                    json.optString("region"),
                    json.optString("city"),
                ).map { it.trim() }
                    .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                    .distinct()

                return IpResult(ip, parts.joinToString(" · "))
            } catch (_: Throwable) {
            }
        }

        return null
    }

    private fun fetchText(url: String): String? {
        var connection: HttpURLConnection? = null

        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
                requestMethod = "GET"
                useCaches = false
                setRequestProperty("User-Agent", "ClashMetaForColorOS")
                setRequestProperty("Accept", "application/json")
            }

            if (connection.responseCode in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    fun request(request: Request) {
        requests.trySend(request)
    }

    companion object {
        /** 连接后稍等 VPN 就绪再开始测试 / 查询 */
        private const val TEST_DELAY_MS = 1500L

        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
