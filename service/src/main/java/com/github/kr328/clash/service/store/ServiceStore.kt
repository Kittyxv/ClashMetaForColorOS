package com.github.kr328.clash.service.store

import android.content.Context
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.service.PreferenceProvider
import com.github.kr328.clash.service.model.AccessControlMode
import java.util.*

class ServiceStore(context: Context) {
    private val store = Store(
        PreferenceProvider
            .createSharedPreferencesFromContext(context)
            .asStoreProvider()
    )

    var activeProfile: UUID? by store.typedString(
        key = "active_profile",
        from = { if (it.isBlank()) null else UUID.fromString(it) },
        to = { it?.toString() ?: "" }
    )

    var bypassPrivateNetwork: Boolean by store.boolean(
        key = "bypass_private_network",
        defaultValue = true
    )

    var accessControlMode: AccessControlMode by store.enum(
        key = "access_control_mode",
        defaultValue = AccessControlMode.AcceptAll,
        values = AccessControlMode.values()
    )

    var accessControlPackages by store.stringSet(
        key = "access_control_packages",
        defaultValue = emptySet()
    )

    var dnsHijacking by store.boolean(
        key = "dns_hijacking",
        defaultValue = true
    )

    var systemProxy by store.boolean(
        key = "system_proxy",
        defaultValue = true
    )

    var allowBypass by store.boolean(
        key = "allow_bypass",
        defaultValue = true
    )

    var allowIpv6 by store.boolean(
        key = "allow_ipv6",
        defaultValue = false
    )

    var tunStackMode by store.string(
        key = "tun_stack_mode",
        defaultValue = "mips"
    )

    var dynamicNotification by store.boolean(
        key = "dynamic_notification",
        defaultValue = true
    )

    // ===================== ColorOS 流体云 =====================

    /**
     * 连接时改用流体云通知（Android 16+ 实时更新胶囊、15 及以下自定义卡片、OPPO 意图共享）。
     * 默认关闭：关闭时与原版一致，由 [dynamicNotification] 决定用动态还是静态通知。
     */
    var fluidCloudEnabled by store.boolean(
        key = "fluid_cloud_enabled",
        defaultValue = false
    )

    /** 展开卡标题是否带上当前模式（「规则模式 · 配置名」）；关闭时只显示配置名 */
    var fluidCloudShowMode by store.boolean(
        key = "fluid_cloud_show_mode",
        defaultValue = true
    )

    /** 流体云卡片上是否显示「规则 / 全局模式」切换按钮 */
    var fluidCloudModeAction by store.boolean(
        key = "fluid_cloud_mode_action",
        defaultValue = true
    )

    /** 流体云展开卡是否显示当前节点（「节点：xxx · 已转发 xxx」） */
    var fluidCloudShowNode by store.boolean(
        key = "fluid_cloud_show_node",
        defaultValue = true
    )

    /** 以下为空时使用 OPPO 公开的调测样例标识（Example.Progress / TAXI / 999800001 / 999900001） */
    var fluidCloudIntentName: String? by store.typedString(
        key = "fluid_cloud_intent_name",
        from = { it.ifBlank { null } },
        to = { it ?: "" }
    )

    var fluidCloudEntityName: String? by store.typedString(
        key = "fluid_cloud_entity_name",
        from = { it.ifBlank { null } },
        to = { it ?: "" }
    )

    var fluidCloudServiceId: String? by store.typedString(
        key = "fluid_cloud_service_id",
        from = { it.ifBlank { null } },
        to = { it ?: "" }
    )

    var fluidCloudLauncherServiceId: String? by store.typedString(
        key = "fluid_cloud_launcher_id",
        from = { it.ifBlank { null } },
        to = { it ?: "" }
    )

    /** 界面当前的主题色（由界面进程写入，「原版配色」写 0）；流体云胶囊的进度条和卡片圆点跟随它，下次连接生效 */
    var fluidCloudAccent by store.int(
        key = "fluid_cloud_accent",
        defaultValue = 0
    )
}