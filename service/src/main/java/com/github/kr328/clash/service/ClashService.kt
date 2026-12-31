package com.github.kr328.clash.service

import android.content.Intent
import android.os.Binder
import android.os.IBinder
import com.github.kr328.clash.common.log.Log
import com.github.kr328.clash.service.clash.clashRuntime
import com.github.kr328.clash.service.clash.module.*
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.service.util.VpnDebugLog
import com.github.kr328.clash.service.util.cancelAndJoinBlocking
import com.github.kr328.clash.service.util.sendClashStarted
import com.github.kr328.clash.service.util.sendClashStopped
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext

class ClashService : BaseService() {
    private val self: ClashService
        get() = this

    private var reason: String? = null

    /** 流体云发布器（与 clashRuntime 完全解耦） */
    private var fluidCloud: FluidCloudModule? = null

    private val runtime = clashRuntime {
        val store = ServiceStore(self)

        val close = install(CloseModule(self))
        val config = install(ConfigurationModule(self))
        val network = install(NetworkObserveModule(self))

        // 前台服务通知保持原版；流体云通知由独立的 FluidCloudModule 用单独的 id 发布
        if (store.dynamicNotification) install(DynamicNotificationModule(self))
        else install(StaticNotificationModule(self))

        install(AppListCacheModule(self))
        install(TimeZoneModule(self))
        install(SuspendModule(self))

        try {
            while (isActive) {
                val quit = select<Boolean> {
                    close.onEvent {
                        VpnDebugLog.log("proxy", "close requested (stop broadcast)")

                        true
                    }
                    config.onEvent {
                        VpnDebugLog.log("proxy", "config changed: ${it.message}")
                        reason = it.message

                        true
                    }
                    network.onEvent {
                        false
                    }
                }

                if (quit) break
            }
        } catch (e: Exception) {
            VpnDebugLog.error("proxy", "runtime thrown", e)
            Log.e("Create clash runtime: ${e.message}", e)

            reason = e.message
        } finally {
            withContext(NonCancellable) {
                VpnDebugLog.log("proxy", "runtime finally: reason=${reason ?: "none"}")
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()

        VpnDebugLog.start(this)
        VpnDebugLog.log("proxy", "onCreate pid=${android.os.Process.myPid()}")

        if (StatusProvider.serviceRunning) {
            VpnDebugLog.log("proxy", "onCreate: StatusProvider.serviceRunning already true -> stopSelf")
            return stopSelf()
        }

        StatusProvider.serviceRunning = true

        StaticNotificationModule.createNotificationChannel(this)
        StaticNotificationModule.notifyLoadingNotification(this)

        if (ServiceStore(this).fluidCloudEnabled) {
            VpnDebugLog.log("proxy", "fluid cloud enabled -> start publisher")
            fluidCloud = FluidCloudModule(this).also { it.start() }
        }

        runtime.launch()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        VpnDebugLog.log("proxy", "onStartCommand flags=$flags startId=$startId")

        sendClashStarted()

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder {
        return Binder()
    }

    override fun onDestroy() {
        VpnDebugLog.log("proxy", "onDestroy reason=${reason ?: "none"}")

        StatusProvider.serviceRunning = false

        sendClashStopped(reason)

        cancelAndJoinBlocking()

        try {
            fluidCloud?.stop()
        } catch (t: Throwable) {
            VpnDebugLog.error("proxy", "stop fluid cloud failed", t)
        }
        fluidCloud = null

        Log.i("ClashService destroyed: ${reason ?: "successfully"}")
        VpnDebugLog.log("proxy", "onDestroy completed")

        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        VpnDebugLog.log("proxy", "onTrimMemory level=$level")

        super.onTrimMemory(level)

        runtime.requestGc()
    }
}