package com.github.kr328.clash.design.store

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.github.kr328.clash.common.store.Store
import com.github.kr328.clash.common.store.asStoreProvider
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.design.model.AppInfoSort
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.theme.AccentColor

class UiStore(context: Context) {
    private val store = Store(
        context
            .getSharedPreferences(PREFERENCE_NAME, Context.MODE_PRIVATE)
            .asStoreProvider()
    )

    /** 是否已同意首次启动时的免责声明 */
    var disclaimerAccepted: Boolean by store.boolean(
        key = "disclaimer_accepted",
        defaultValue = false
    )

    var enableVpn: Boolean by store.boolean(
        key = "enable_vpn",
        defaultValue = true
    )

    var darkMode: DarkMode by store.enum(
        key = "dark_mode",
        defaultValue = DarkMode.Auto,
        values = DarkMode.values()
    )

    private var accentColorStored: AccentColor by store.enum(
        key = "accent_color",
        defaultValue = AccentColor.Default,
        values = AccentColor.values()
    )

    /** 主题色，默认「原版配色」；「跟随壁纸」在 Android 12 以下不可用，按原版配色处理 */
    var accentColor: AccentColor
        get() = accentColorStored.takeIf { it.isAvailable } ?: AccentColor.Default
        set(value) {
            accentColorStored = value
        }

    /** 自定义主题色：浅色 / 深色模式各一个 ARGB */
    var customAccentLight: Int by store.int(
        key = "custom_accent_light",
        defaultValue = 0xFF3B6FD4.toInt()
    )

    var customAccentDark: Int by store.int(
        key = "custom_accent_dark",
        defaultValue = 0xFF2F6FE0.toInt()
    )

    /** 深色模式下使用 AMOLED 纯黑背景 / 卡片 */
    var amoledBlack: Boolean by store.boolean(
        key = "amoled_black",
        defaultValue = false
    )

    /** 主页自定义壁纸 */
    var homeWallpaperEnabled: Boolean by store.boolean(
        key = "home_wallpaper_enabled",
        defaultValue = false
    )

    /** 壁纸模糊半径（dp，0 为关闭） */
    var homeWallpaperBlur: Int by store.int(
        key = "home_wallpaper_blur",
        defaultValue = 12
    )

    /** 壁纸上的黑色遮罩强度（百分比 0-80） */
    var homeWallpaperDim: Int by store.int(
        key = "home_wallpaper_dim",
        defaultValue = 25
    )

    /** 浅色 / 深色模式下的卡片不透明度（百分比） */
    var homeCardAlphaLight: Int by store.int(
        key = "home_card_alpha_light",
        defaultValue = 85
    )

    var homeCardAlphaDark: Int by store.int(
        key = "home_card_alpha_dark",
        defaultValue = 85
    )

    /** 主页各卡片是否显示 */
    var homeShowSpeed: Boolean by store.boolean(
        key = "home_show_speed",
        defaultValue = true
    )

    var homeShowModeTraffic: Boolean by store.boolean(
        key = "home_show_mode_traffic",
        defaultValue = true
    )

    var homeShowNode: Boolean by store.boolean(
        key = "home_show_node",
        defaultValue = true
    )

    var homeShowSubscription: Boolean by store.boolean(
        key = "home_show_subscription",
        defaultValue = true
    )

    var homeShowIp: Boolean by store.boolean(
        key = "home_show_ip",
        defaultValue = true
    )

    var homeShowLatency: Boolean by store.boolean(
        key = "home_show_latency",
        defaultValue = true
    )

    /** 主页卡片顺序（逗号分隔的 HomeCard.key），空表示默认顺序 */
    var homeCardOrder: String by store.string(
        key = "home_card_order",
        defaultValue = ""
    )

    var hideAppIcon: Boolean by store.boolean(
        key = "hide_app_icon",
        defaultValue = context.packageManager.getComponentEnabledSetting(context.mainActivityAlias)
            .let { state ->
                state != PackageManager.COMPONENT_ENABLED_STATE_ENABLED &&
                        state != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            },
    )

    var hideFromRecents: Boolean by store.boolean(
        key = "hide_from_recents",
        defaultValue = false,
    )

    var proxyExcludeNotSelectable by store.boolean(
        key = "proxy_exclude_not_selectable",
        defaultValue = false,
    )

    var proxyLine: Int by store.int(
        key = "proxy_line",
        defaultValue = 2
    )

    var proxySort: ProxySort by store.enum(
        key = "proxy_sort",
        defaultValue = ProxySort.Default,
        values = ProxySort.values()
    )

    var proxyLastGroup: String by store.string(
        key = "proxy_last_group",
        defaultValue = ""
    )

    var accessControlSort: AppInfoSort by store.enum(
        key = "access_control_sort",
        defaultValue = AppInfoSort.Label,
        values = AppInfoSort.values(),
    )

    var accessControlReverse: Boolean by store.boolean(
        key = "access_control_reverse",
        defaultValue = false
    )

    var accessControlSystemApp: Boolean by store.boolean(
        key = "access_control_system_app",
        defaultValue = false,
    )

    companion object {
        private const val PREFERENCE_NAME = "ui"

        val Context.mainActivityAlias: ComponentName
            get() = ComponentName(this, "com.github.kr328.clash.MainActivityAlias")
    }
}