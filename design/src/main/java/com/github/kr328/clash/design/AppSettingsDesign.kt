package com.github.kr328.clash.design

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.model.Behavior
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.theme.AccentColor
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.service.store.ServiceStore

class AppSettingsDesign(
    context: Context,
    uiStore: UiStore,
    srvStore: ServiceStore,
    behavior: Behavior,
    running: Boolean,
) : Design<AppSettingsDesign.Request>(context) {
    enum class Request {
        ReCreateAllActivities,
        ExportBackup,
        ImportBackup,
    }

    private val binding = DesignSettingsCommonBinding
        .inflate(context.layoutInflater, context.root, false)

    override val root: View
        get() = binding.root

    init {
        binding.surface = surface

        binding.activityBarLayout.applyFrom(context)

        binding.scrollRoot.bindAppBarElevation(binding.activityBarLayout)

        val screen = preferenceScreen(context) {
            category(R.string.behavior)

            switch(
                value = behavior::autoRestart,
                icon = R.drawable.ic_baseline_restore,
                title = R.string.auto_restart,
                summary = R.string.allow_clash_auto_restart,
            )

            category(R.string.interface_)

            selectableList(
                value = uiStore::darkMode,
                values = DarkMode.values(),
                valuesText = arrayOf(
                    R.string.follow_system_android_10,
                    R.string.always_light,
                    R.string.always_dark
                ),
                icon = R.drawable.ic_baseline_brightness_4,
                title = R.string.dark_mode
            ) {
                listener = OnChangedListener {
                    requests.trySend(Request.ReCreateAllActivities)
                }
            }

            // 「跟随壁纸」只在 Android 12+ 列出
            val accentColors = AccentColor.values().filter { it.isAvailable }.toTypedArray()

            selectableList(
                value = uiStore::accentColor,
                values = accentColors,
                valuesText = accentColors.map { it.labelRes }.toTypedArray(),
                icon = R.drawable.ic_fluid_palette,
                title = R.string.theme_color
            ) {
                listener = OnChangedListener {
                    requests.trySend(Request.ReCreateAllActivities)
                }
            }

            category(R.string.service)

            switch(
                value = srvStore::dynamicNotification,
                icon = R.drawable.ic_baseline_domain,
                title = R.string.show_traffic,
                summary = R.string.show_traffic_summary
            ) {
                enabled = !running
            }

            // ColorOS 流体云 / 实时活动通知（Android 16+ Live Updates）
            switch(
                value = srvStore::fluidCloudEnabled,
                icon = R.drawable.ic_fluid_cloud,
                title = R.string.fluid_cloud,
                summary = R.string.fluid_cloud_summary,
            ) {
                enabled = !running
            }

            clickable(
                title = R.string.fluid_cloud_promotion,
                icon = R.drawable.ic_fluid_cloud,
                summary = R.string.fluid_cloud_promotion_summary,
            ) {
                clicked {
                    openFluidCloudPromotionSettings(context)
                }
            }

            // 流体云展开卡标题显示「规则模式 · 配置名」
            switch(
                value = srvStore::fluidCloudShowMode,
                icon = R.drawable.ic_fluid_cloud,
                title = R.string.fluid_cloud_show_mode,
                summary = R.string.fluid_cloud_show_mode_summary,
            ) {
                enabled = !running
            }

            // 流体云卡片快捷切换规则 / 全局模式
            switch(
                value = srvStore::fluidCloudModeAction,
                icon = R.drawable.ic_fluid_cloud,
                title = R.string.fluid_cloud_mode_action,
                summary = R.string.fluid_cloud_mode_action_summary,
            ) {
                enabled = !running
            }

            // 流体云展开卡显示当前节点
            switch(
                value = srvStore::fluidCloudShowNode,
                icon = R.drawable.ic_fluid_cloud,
                title = R.string.fluid_cloud_show_node,
                summary = R.string.fluid_cloud_show_node_summary,
            ) {
                enabled = !running
            }

            category(R.string.backup)

            clickable(
                title = R.string.backup_export,
                icon = R.drawable.ic_backup_export,
                summary = R.string.backup_export_summary,
            ) {
                clicked {
                    requests.trySend(Request.ExportBackup)
                }
            }

            clickable(
                title = R.string.backup_import,
                icon = R.drawable.ic_backup_import,
                summary = R.string.backup_import_summary,
            ) {
                clicked {
                    requests.trySend(Request.ImportBackup)
                }
            }
        }

        binding.content.addView(screen.root)
    }
}

/** 打开系统「实时更新 / 流体云」逐应用授权页（Android 16+），不可用时逐级回退到通知设置 / 应用详情 */
private fun openFluidCloudPromotionSettings(context: Context) {
    val packageName = context.packageName
    val candidates = mutableListOf<Intent>()

    if (Build.VERSION.SDK_INT >= 36) {
        candidates.add(
            Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }
    candidates.add(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
    )
    candidates.add(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    )

    for (intent in candidates) {
        if (context !is android.app.Activity) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}
