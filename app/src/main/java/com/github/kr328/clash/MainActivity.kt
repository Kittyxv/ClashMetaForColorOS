package com.github.kr328.clash

import android.content.Intent
import android.content.pm.PackageManager
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.github.kr328.clash.common.constants.Intents
import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.ticker
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.Proxy
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.core.model.TunnelState
import com.github.kr328.clash.design.MainDesign
import com.github.kr328.clash.design.ui.ToastDuration
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import com.github.kr328.clash.core.bridge.*
import com.github.kr328.clash.service.model.Profile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import com.github.kr328.clash.design.R as DesignR

class MainActivity : BaseActivity<MainDesign>() {
    override suspend fun main() {
        if (!ensureDisclaimerAccepted()) {
            finish()
            return
        }

        val design = MainDesign(this)

        setContentDesign(design)

        design.fetch()

        val ticker = ticker(TimeUnit.SECONDS.toMillis(1))

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStart,
                        Event.ServiceRecreated,
                        Event.ClashStop, Event.ClashStart,
                        Event.ProfileLoaded, Event.ProfileChanged -> design.fetch()
                        Event.ProfileUpdateCompleted -> {
                            val wasUpdating = design.setSubscriptionUpdating(false)

                            design.fetch()

                            if (wasUpdating) {
                                design.showToast(DesignR.string.dashboard_sub_updated, ToastDuration.Short)
                            }
                        }
                        Event.ProfileUpdateFailed -> {
                            val wasUpdating = design.setSubscriptionUpdating(false)

                            design.fetch()

                            if (wasUpdating) {
                                design.showToast(DesignR.string.dashboard_sub_update_failed, ToastDuration.Short)
                            }
                        }
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        MainDesign.Request.ToggleStatus -> {
                            if (clashRunning)
                                stopClashService()
                            else
                                design.startClash()
                        }
                        MainDesign.Request.OpenProxy ->
                            startActivity(ProxyActivity::class.intent)
                        MainDesign.Request.OpenProfiles ->
                            startActivity(ProfilesActivity::class.intent)
                        MainDesign.Request.OpenProviders ->
                            startActivity(ProvidersActivity::class.intent)
                        MainDesign.Request.OpenLogs -> {
                            if (LogcatService.running) {
                                startActivity(LogcatActivity::class.intent)
                            } else {
                                startActivity(LogsActivity::class.intent)
                            }
                        }
                        MainDesign.Request.OpenSettings ->
                            startActivity(SettingsActivity::class.intent)
                        MainDesign.Request.OpenHelp ->
                            startActivity(HelpActivity::class.intent)
                        MainDesign.Request.OpenAbout ->
                            design.showAbout(queryAppVersionName())
                        MainDesign.Request.SwitchRuleMode ->
                            design.patchMode(TunnelState.Mode.Rule)
                        MainDesign.Request.SwitchGlobalMode ->
                            design.patchMode(TunnelState.Mode.Global)
                        MainDesign.Request.SwitchDirectMode ->
                            design.patchMode(TunnelState.Mode.Direct)
                        MainDesign.Request.RefreshLatency ->
                            design.runLatencyTest()
                        MainDesign.Request.RefreshIp ->
                            design.runIpLookup()
                        MainDesign.Request.UpdateSubscription -> {
                            val active = withProfile { queryActive() }

                            if (active != null && active.type == Profile.Type.Url) {
                                if (design.setSubscriptionUpdating(true)) {
                                    try {
                                        withProfile { update(active.uuid) }
                                    } catch (_: Throwable) {
                                        design.setSubscriptionUpdating(false)
                                    }
                                }
                            }
                        }
                        MainDesign.Request.OptimizeNode -> launch {
                            if (clashRunning) {
                                optimizeNode(design)
                            }
                        }
                    }
                }
                if (clashRunning) {
                    ticker.onReceive {
                        design.fetchTraffic()
                    }
                }
            }
        }
    }

    /** 首次启动展示免责声明，必须明确同意后才能继续使用 */
    private suspend fun ensureDisclaimerAccepted(): Boolean {
        if (uiStore.disclaimerAccepted) return true

        val accepted = withContext(Dispatchers.Main) {
            suspendCoroutine<Boolean> { continuation ->
                val dialog: AlertDialog = MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(DesignR.string.disclaimer_title)
                    .setMessage(DesignR.string.disclaimer_message)
                    .setCancelable(false)
                    .setPositiveButton(DesignR.string.disclaimer_agree) { _, _ ->
                        continuation.resume(true)
                    }
                    .setNegativeButton(DesignR.string.disclaimer_disagree) { _, _ ->
                        continuation.resume(false)
                    }
                    .create()

                dialog.setCanceledOnTouchOutside(false)
                dialog.show()
            }
        }

        if (accepted) {
            uiStore.disclaimerAccepted = true
        }

        return accepted
    }

    private suspend fun MainDesign.fetch() {
        applyAppearance()
        setClashRunning(clashRunning)

        val state = withClash {
            queryTunnelState()
        }
        val providers = withClash {
            queryProviders()
        }

        setMode(state.mode)
        setHasProviders(providers.isNotEmpty())

        setProfile(withProfile { queryActive() })

        fetchNode()
    }

    // 主 Selector 组（规则模式取第一个可选组，全局模式是 GLOBAL）当前选中的节点
    private suspend fun MainDesign.fetchNode() {
        if (!clashRunning) {
            setNodeInfo(null)
            return
        }

        val groupName = withClash {
            queryProxyGroupNames(true).ifEmpty { queryProxyGroupNames(false) }
        }.firstOrNull()

        if (groupName == null) {
            setNodeInfo(null)
            return
        }

        val group = withClash { queryProxyGroup(groupName, ProxySort.Default) }
        val now = group.now

        if (now.isBlank()) {
            setNodeInfo(null)
            return
        }

        val proxy = group.proxies.firstOrNull { it.name == now }

        setNodeInfo(
            MainDesign.NodeInfo(
                group = groupName,
                name = now,
                title = proxy?.title?.ifBlank { now } ?: now,
                delay = proxy?.delay ?: 0,
            )
        )
    }

    // 一键「测速并切最快」：对主 Selector 组里的每个节点单独并发测速，边测边挑最快
    private suspend fun optimizeNode(design: MainDesign) {
        if (!design.startNodeOptimize()) return

        val result = try {
            val groupName = withClash {
                queryProxyGroupNames(true).ifEmpty { queryProxyGroupNames(false) }
            }.firstOrNull()

            if (groupName == null) null else pickFastestNode(groupName, design)
        } catch (_: Throwable) {
            null
        }

        design.finishNodeOptimize(result)
    }

    /**
     * 并发测速并挑最快节点：
     * 每个候选节点各自走一次短超时 [PROXY_TEST_TIMEOUT_MS] 的 URL 测速，谁先回来先更新；
     * 拿到可用结果后稳定 [OPTIMIZE_SETTLE_MS] 没有更快的就立刻切换，不再等死节点 5 秒超时，
     * 整体最多等 [OPTIMIZE_MAX_WAIT_MS]。
     */
    private suspend fun pickFastestNode(groupName: String, design: MainDesign): MainDesign.NodeInfo? {
        val group = withClash { queryProxyGroup(groupName, ProxySort.Default) }
        val targets = group.proxies.filter { it.isSpeedTestCandidate() }

        if (targets.isEmpty()) return null

        var best: MainDesign.NodeInfo? = null
        var bestAt = 0L
        val startedAt = SystemClock.elapsedRealtime()
        val results = Channel<Pair<Proxy, Int>>(Channel.UNLIMITED)
        val limit = Semaphore(PROXY_TEST_CONCURRENCY)

        return coroutineScope {
            val jobs = targets.map { proxy ->
                launch(Dispatchers.IO) {
                    val delay = try {
                        limit.withPermit {
                            withClash { proxyDelay(proxy.name, "", PROXY_TEST_TIMEOUT_MS) }
                        }
                    } catch (_: Throwable) {
                        -1
                    }

                    results.trySend(proxy to delay)
                }
            }

            try {
                var received = 0

                while (received < targets.size) {
                    val now = SystemClock.elapsedRealtime()
                    val deadline = if (best != null) {
                        minOf(bestAt + OPTIMIZE_SETTLE_MS, startedAt + OPTIMIZE_MAX_WAIT_MS)
                    } else {
                        startedAt + OPTIMIZE_MAX_WAIT_MS
                    }

                    if (now >= deadline) break

                    val item = withTimeoutOrNull(deadline - now) { results.receive() } ?: break
                    received++

                    val (proxy, delay) = item
                    if (delay > 0) {
                        val current = best

                        if (current == null || delay < current.delay) {
                            best = MainDesign.NodeInfo(
                                group = groupName,
                                name = proxy.name,
                                title = proxy.title.ifBlank { proxy.name },
                                delay = delay,
                            )
                            bestAt = SystemClock.elapsedRealtime()
                            design.updateNodeOptimizeBest(delay)
                        }
                    }
                }
            } finally {
                jobs.forEach { it.cancel() }
            }

            val chosen = best ?: return@coroutineScope null

            val ok = try {
                withClash { patchSelector(groupName, chosen.name) }
            } catch (_: Throwable) {
                false
            }

            if (ok) chosen else null
        }
    }

    private suspend fun MainDesign.fetchTraffic() {
        withClash {
            setTraffic(queryTrafficNow(), queryTrafficTotal())
        }
    }

    // 与代理页的模式切换一致：写入本次会话的覆写，内核重载后 ProfileLoaded 会再刷新一次
    private suspend fun MainDesign.patchMode(mode: TunnelState.Mode) {
        if (!clashRunning)
            return

        withClash {
            val o = queryOverride(Clash.OverrideSlot.Session)

            o.mode = mode

            patchOverride(Clash.OverrideSlot.Session, o)
        }

        setMode(mode)
    }

    private suspend fun MainDesign.startClash() {
        val active = withProfile { queryActive() }

        if (active == null || !active.imported) {
            showToast(DesignR.string.no_profile_selected, ToastDuration.Long) {
                setAction(DesignR.string.profiles) {
                    startActivity(ProfilesActivity::class.intent)
                }
            }

            return
        }

        val vpnRequest = startClashService()

        try {
            if (vpnRequest != null) {
                val result = startActivityForResult(
                    ActivityResultContracts.StartActivityForResult(),
                    vpnRequest
                )

                if (result.resultCode == RESULT_OK)
                    startClashService()
            }
        } catch (e: Exception) {
            design?.showToast(DesignR.string.unable_to_start_vpn, ToastDuration.Long)
        }
    }

    private suspend fun queryAppVersionName(): String {
        return withContext(Dispatchers.IO) {
            packageManager.getPackageInfo(packageName, 0).versionName + "\n" + Bridge.nativeCoreVersion().replace("_", "-")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val requestPermissionLauncher =
                registerForActivityResult(RequestPermission()
                ) { isGranted: Boolean ->
                }
            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        setupShortcuts()
    }

    private fun setupShortcuts() {
        // Skip dynamic shortcut setup when the app icon is hidden.
        if (uiStore.hideAppIcon) return

        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or
            Intent.FLAG_ACTIVITY_NO_ANIMATION

        val toggle = ShortcutInfoCompat.Builder(this, "toggle_clash")
            .setShortLabel(getString(DesignR.string.shortcut_toggle_short))
            .setLongLabel(getString(DesignR.string.shortcut_toggle_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_all))
            .setIntent(
                Intent(Intents.ACTION_TOGGLE_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(0)
            .build()

        val start = ShortcutInfoCompat.Builder(this, "start_clash")
            .setShortLabel(getString(DesignR.string.shortcut_start_short))
            .setLongLabel(getString(DesignR.string.shortcut_start_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_on))
            .setIntent(
                Intent(Intents.ACTION_START_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(1)
            .build()

        val stop = ShortcutInfoCompat.Builder(this, "stop_clash")
            .setShortLabel(getString(DesignR.string.shortcut_stop_short))
            .setLongLabel(getString(DesignR.string.shortcut_stop_long))
            .setIcon(IconCompat.createWithResource(this, R.drawable.ic_toggle_off))
            .setIntent(
                Intent(Intents.ACTION_STOP_CLASH)
                    .setClassName(this, ExternalControlActivity::class.java.name)
                    .addFlags(flags)
            )
            .setRank(2)
            .build()

        ShortcutManagerCompat.setDynamicShortcuts(this, listOf(toggle, start, stop))
    }

    companion object {
        /** 单个节点测速的超时（毫秒），比内核默认的 5s 短，死节点不拖时间 */
        private const val PROXY_TEST_TIMEOUT_MS = 1500

        /** 同时测速的节点数上限 */
        private const val PROXY_TEST_CONCURRENCY = 12

        /** 出现最快结果后，再等这么久没有更快的就立即切换 */
        private const val OPTIMIZE_SETTLE_MS = 500L

        /** 一次「测速并切最快」整体最多等待的时间 */
        private const val OPTIMIZE_MAX_WAIT_MS = 3000L

        /** 不参与测速的特殊出站 */
        private val SPECIAL_TYPES = setOf("direct", "reject", "rejectdrop", "pass", "compatible", "dns")

        private fun Proxy.isSpeedTestCandidate(): Boolean {
            return !isGroup && type.lowercase() !in SPECIAL_TYPES
        }
    }
}
