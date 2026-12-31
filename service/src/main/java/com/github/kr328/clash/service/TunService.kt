package com.github.kr328.clash.service

import android.annotation.TargetApi
import android.app.PendingIntent
import android.content.Intent
import android.net.ProxyInfo
import android.net.VpnService
import android.os.Build
import com.github.kr328.clash.common.compat.pendingIntentFlags
import com.github.kr328.clash.common.constants.Components
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.clash.clashRuntime
import com.github.kr328.clash.service.clash.module.*
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.VpnDebugLog
import com.github.kr328.clash.service.util.cancelAndJoinBlocking
import com.github.kr328.clash.service.util.parseCIDR
import com.github.kr328.clash.service.util.sendClashStarted
import com.github.kr328.clash.service.util.sendClashStopped
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select

class TunService : VpnService(), CoroutineScope by CoroutineScope(Dispatchers.Default) {
    private val self: TunService
        get() = this

    private var reason: String? = null

    /** 流体云发布器（与 clashRuntime 完全解耦，任何异常都不会影响 VPN 运行时） */
    private var fluidCloud: FluidCloudModule? = null

    private val runtime = clashRuntime {
        val store = ServiceStore(self)

        val close = install(CloseModule(self))
        val tun = install(TunModule(self))
        val config = install(ConfigurationModule(self))
        val network = install(NetworkObserveModule(self))

        // 前台服务通知保持原版：流体云通知由独立的 FluidCloudModule 用单独的 id 发布，
        // 系统回收 / 划掉流体云通知不会影响前台服务，也不会连带断开 VPN。
        if (store.dynamicNotification) install(DynamicNotificationModule(self))
        else install(StaticNotificationModule(self))

        install(AppListCacheModule(self))
        install(TimeZoneModule(self))
        install(SuspendModule(self))

        try {
            tun.open()
            VpnDebugLog.log("vpn", "tun opened (allowIpv6=${store.allowIpv6} bypassPrivate=${store.bypassPrivateNetwork} dynamicNotification=${store.dynamicNotification})")

            while (isActive) {
                val quit = select<Boolean> {
                    close.onEvent {
                        VpnDebugLog.log("vpn", "close requested (stop broadcast)")

                        true
                    }
                    config.onEvent {
                        VpnDebugLog.log("vpn", "config changed: ${it.message}")
                        reason = it.message

                        true
                    }
                    network.onEvent { n ->
                        if (Build.VERSION.SDK_INT in 22..28) @TargetApi(22) {
                            setUnderlyingNetworks(n?.let { arrayOf(it) })
                        }

                        false
                    }
                }

                if (quit) break
            }
        } catch (e: Exception) {
            VpnDebugLog.error("vpn", "runtime thrown", e)
            Log.e("Create clash runtime: ${e.message}", e)

            reason = e.message
        } finally {
            withContext(NonCancellable) {
                VpnDebugLog.log("vpn", "runtime finally: closing tun, reason=${reason ?: "none"}")
                tun.close()

                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        VpnDebugLog.start(this)
        installCrashLogger()
        VpnDebugLog.log("vpn", "onCreate pid=${android.os.Process.myPid()}")

        if (StatusProvider.serviceRunning) {
            VpnDebugLog.log("vpn", "onCreate: StatusProvider.serviceRunning already true -> stopSelf")
            return stopSelf()
        }

        StatusProvider.serviceRunning = true

        StaticNotificationModule.createNotificationChannel(this)
        StaticNotificationModule.notifyLoadingNotification(this)

        if (ServiceStore(this).fluidCloudEnabled) {
            VpnDebugLog.log("vpn", "fluid cloud enabled -> start publisher")
            fluidCloud = FluidCloudModule(this).also { it.start() }
        }

        runtime.launch()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        VpnDebugLog.log("vpn", "onStartCommand flags=$flags startId=$startId")

        sendClashStarted()

        return super.onStartCommand(intent, flags, startId)
    }

    override fun onRevoke() {
        VpnDebugLog.log("vpn", "onRevoke: VPN revoked by system / another VPN app")

        super.onRevoke()
    }

    override fun onDestroy() {
        VpnDebugLog.log("vpn", "onDestroy reason=${reason ?: "none"}")

        TunModule.requestStop()

        StatusProvider.serviceRunning = false

        sendClashStopped(reason)

        cancelAndJoinBlocking()

        try {
            fluidCloud?.stop()
        } catch (t: Throwable) {
            VpnDebugLog.error("vpn", "stop fluid cloud failed", t)
        }
        fluidCloud = null

        Log.i("TunService destroyed: ${reason ?: "successfully"}")
        VpnDebugLog.log("vpn", "onDestroy completed")

        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        VpnDebugLog.log("vpn", "onTrimMemory level=$level")

        super.onTrimMemory(level)

        runtime.requestGc()
    }

    override fun onLowMemory() {
        VpnDebugLog.log("vpn", "onLowMemory")

        super.onLowMemory()
    }

    /** 后台进程里的 Java 崩溃写进诊断日志，方便从应用「日志」页导出 */
    private fun installCrashLogger() {
        synchronized(crashLoggerLock) {
            if (crashLoggerInstalled) return
            crashLoggerInstalled = true

            val previous = Thread.getDefaultUncaughtExceptionHandler()

            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    VpnDebugLog.error("crash", "uncaught exception in thread ${thread.name}", throwable)
                } catch (_: Throwable) {
                }

                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun TunModule.open() {
        val store = ServiceStore(self)

        val device = with(Builder()) {
            // Interface address
            addAddress(TUN_GATEWAY, TUN_SUBNET_PREFIX)
            if (store.allowIpv6) {
                addAddress(TUN_GATEWAY6, TUN_SUBNET_PREFIX6)
            }

            // Route
            if (store.bypassPrivateNetwork) {
                resources.getStringArray(R.array.bypass_private_route).map(::parseCIDR).forEach {
                    addRoute(it.ip, it.prefix)
                }
                if (store.allowIpv6) {
                    resources.getStringArray(R.array.bypass_private_route6).map(::parseCIDR).forEach {
                        addRoute(it.ip, it.prefix)
                    }
                }

                // Route of virtual DNS
                addRoute(TUN_DNS, 32)
                if (store.allowIpv6) {
                    addRoute(TUN_DNS6, 128)
                }
            } else {
                addRoute(NET_ANY, 0)
                if (store.allowIpv6) {
                    addRoute(NET_ANY6, 0)
                }
            }

            // Access Control
            when (store.accessControlMode) {
                AccessControlMode.AcceptAll -> Unit
                AccessControlMode.AcceptSelected -> {
                    (store.accessControlPackages + packageName).forEach {
                        runCatching { addAllowedApplication(it) }
                    }
                }
                AccessControlMode.DenySelected -> {
                    (store.accessControlPackages - packageName).forEach {
                        runCatching { addDisallowedApplication(it) }
                    }
                }
            }

            // Blocking
            setBlocking(false)

            // Mtu
            setMtu(TUN_MTU)

            // Session Name
            setSession("Clash")

            // Virtual Dns Server
            addDnsServer(TUN_DNS)
            if (store.allowIpv6) {
                addDnsServer(TUN_DNS6)
            }

            // Open MainActivity
            setConfigureIntent(
                PendingIntent.getActivity(
                    self,
                    R.id.nf_vpn_status,
                    Intent().setComponent(Components.MAIN_ACTIVITY),
                    pendingIntentFlags(PendingIntent.FLAG_UPDATE_CURRENT)
                )
            )

            // Metered
            if (Build.VERSION.SDK_INT >= 29) {
                setMetered(false)
            }

            // System Proxy
            if (Build.VERSION.SDK_INT >= 29 && store.systemProxy) {
                listenHttp()?.let {
                    setHttpProxy(
                        ProxyInfo.buildDirectProxy(
                            it.address.hostAddress,
                            it.port,
                            HTTP_PROXY_BLACK_LIST + if (store.bypassPrivateNetwork) HTTP_PROXY_LOCAL_LIST else emptyList()
                        )
                    )
                }
            }

            if (store.allowBypass) {
                allowBypass()
            }

            TunModule.TunDevice(
                fd = establish()?.detachFd()
                    ?: throw NullPointerException("Establish VPN rejected by system"),
                stack = store.tunStackMode,
                gateway = "$TUN_GATEWAY/$TUN_SUBNET_PREFIX" + if (store.allowIpv6) ",$TUN_GATEWAY6/$TUN_SUBNET_PREFIX6" else "",
                portal = TUN_PORTAL + if (store.allowIpv6) ",$TUN_PORTAL6" else "",
                dns = if (store.dnsHijacking) NET_ANY else (TUN_DNS + if (store.allowIpv6) ",$TUN_DNS6" else ""),
            )
        }

        attach(device)
    }

    companion object {
        private val crashLoggerLock = Any()

        @Volatile
        private var crashLoggerInstalled = false

        private const val TUN_MTU = 9000
        private const val TUN_SUBNET_PREFIX = 30
        private const val TUN_GATEWAY = "172.19.0.1"
        private const val TUN_SUBNET_PREFIX6 = 126
        private const val TUN_GATEWAY6 = "fdfe:dcba:9876::1"
        private const val TUN_PORTAL = "172.19.0.2"
        private const val TUN_PORTAL6 = "fdfe:dcba:9876::2"
        private const val TUN_DNS = TUN_PORTAL
        private const val TUN_DNS6 = TUN_PORTAL6
        private const val NET_ANY = "0.0.0.0"
        private const val NET_ANY6 = "::"

        private val HTTP_PROXY_LOCAL_LIST: List<String> = listOf(
            "localhost",
            "*.local",
            "127.*",
            "10.*",
            "172.16.*",
            "172.17.*",
            "172.18.*",
            "172.19.*",
            "172.2*",
            "172.30.*",
            "172.31.*",
            "192.168.*"
        )
        private val HTTP_PROXY_BLACK_LIST: List<String> = listOf(
            "*zhihu.com",
            "*zhimg.com",
            "*jd.com",
            "100ime-iat-api.xfyun.cn",
            "*360buyimg.com",
        )
    }
}
