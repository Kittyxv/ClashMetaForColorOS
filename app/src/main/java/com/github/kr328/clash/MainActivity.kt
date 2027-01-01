package com.github.kr328.clash

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import com.github.kr328.clash.design.R as DesignR

class MainActivity : BaseActivity<MainDesign>() {
    override suspend fun main() {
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

    private suspend fun MainDesign.fetch() {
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

    // 一键「测速并切最快」：对主 Selector 组做健康检查，取延迟最低的可用节点并切换
    private suspend fun optimizeNode(design: MainDesign) {
        if (!design.startNodeOptimize()) return

        val result = try {
            withTimeoutOrNull(OPTIMIZE_TIMEOUT_MS) {
                withClash {
                    val groupName = queryProxyGroupNames(true).ifEmpty { queryProxyGroupNames(false) }.firstOrNull()
                        ?: return@withClash null

                    healthCheck(groupName)

                    val group = queryProxyGroup(groupName, ProxySort.Delay)
                    val best = group.proxies.firstOrNull { it.isSpeedTestCandidate() }
                        ?: return@withClash null

                    if (!patchSelector(groupName, best.name)) {
                        return@withClash null
                    }

                    MainDesign.NodeInfo(
                        group = groupName,
                        name = best.name,
                        title = best.title.ifBlank { best.name },
                        delay = best.delay,
                    )
                }
            }
        } catch (_: Throwable) {
            null
        }

        design.finishNodeOptimize(result)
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
        private const val OPTIMIZE_TIMEOUT_MS = 20_000L

        /** 不参与「切最快」的特殊出站 */
        private val NON_PROXY_TYPES = setOf("direct", "reject", "rejectdrop", "pass", "compatible", "dns")

        private fun Proxy.isSpeedTestCandidate(): Boolean {
            return !isGroup && delay > 0 && type.lowercase() !in NON_PROXY_TYPES
        }
    }
}
