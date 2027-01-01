package com.github.kr328.clash.design

import android.content.Context
import android.view.View
import com.github.kr328.clash.design.databinding.DesignSettingsCommonBinding
import com.github.kr328.clash.design.dialog.showCardOrderDialog
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.model.HomeCard
import com.github.kr328.clash.design.preference.*
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.design.theme.AccentColor
import com.github.kr328.clash.design.theme.HomeTheme
import com.github.kr328.clash.design.util.applyFrom
import com.github.kr328.clash.design.util.bindAppBarElevation
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.github.kr328.clash.design.util.showColorPickerDialog

/** 设置 → 主题外观：深色模式、主题色、AMOLED、主页壁纸与卡片显示/顺序 */
class ThemeDesign(
    context: Context,
    uiStore: UiStore,
) : Design<ThemeDesign.Request>(context) {
    enum class Request {
        ReCreateAllActivities,
        PickWallpaper,
        RemoveWallpaper,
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

            // 「跟随壁纸」只在 Android 12+ 列出，「自定义」只在 Android 11+ 列出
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

            // 自定义主题色：选「自定义」后展开浅色 / 深色两个取色项
            if (uiStore.accentColor == AccentColor.Custom) {
                clickable(
                    title = R.string.accent_custom_light,
                    icon = R.drawable.ic_fluid_palette,
                ) {
                    summary = HomeTheme.formatHex(uiStore.customAccentLight)
                    clicked {
                        showColorPickerDialog(
                            context,
                            context.getString(R.string.accent_custom_light),
                            uiStore.customAccentLight,
                        ) { color ->
                            uiStore.customAccentLight = color or 0xFF000000.toInt()
                            requests.trySend(Request.ReCreateAllActivities)
                        }
                    }
                }

                clickable(
                    title = R.string.accent_custom_dark,
                    icon = R.drawable.ic_fluid_palette,
                ) {
                    summary = HomeTheme.formatHex(uiStore.customAccentDark)
                    clicked {
                        showColorPickerDialog(
                            context,
                            context.getString(R.string.accent_custom_dark),
                            uiStore.customAccentDark,
                        ) { color ->
                            uiStore.customAccentDark = color or 0xFF000000.toInt()
                            requests.trySend(Request.ReCreateAllActivities)
                        }
                    }
                }
            }

            // AMOLED 纯黑只在深色模式下出现
            if (HomeTheme.isNight(context)) {
                switch(
                    value = uiStore::amoledBlack,
                    icon = R.drawable.ic_baseline_brightness_4,
                    title = R.string.amoled_black,
                    summary = R.string.amoled_black_summary,
                ) {
                    listener = OnChangedListener {
                        requests.trySend(Request.ReCreateAllActivities)
                    }
                }
            }

            // ===================== 主页外观 =====================
            category(R.string.dashboard_appearance)

            val hasWallpaper = HomeTheme.hasWallpaper(context)

            clickable(
                title = R.string.home_wallpaper_pick,
                icon = R.drawable.ic_dashboard_wallpaper,
                summary = if (hasWallpaper) R.string.home_wallpaper_picked else R.string.home_wallpaper_not_picked,
            ) {
                clicked {
                    requests.trySend(Request.PickWallpaper)
                }
            }

            if (hasWallpaper) {
                clickable(
                    title = R.string.home_wallpaper_remove,
                    icon = R.drawable.ic_baseline_delete,
                    summary = R.string.home_wallpaper_remove_summary,
                ) {
                    clicked {
                        requests.trySend(Request.RemoveWallpaper)
                    }
                }
            }

            switch(
                value = uiStore::homeWallpaperEnabled,
                icon = R.drawable.ic_dashboard_wallpaper,
                title = R.string.home_wallpaper_enabled,
                summary = R.string.home_wallpaper_enabled_summary,
            ) {
                enabled = hasWallpaper
            }

            slider(
                value = uiStore::homeWallpaperBlur,
                range = 0..30,
                icon = R.drawable.ic_dashboard_wallpaper,
                title = R.string.home_wallpaper_blur,
                summaryFormatter = { value ->
                    if (value == 0) context.getString(R.string.home_wallpaper_blur_off)
                    else context.getString(R.string.format_slider_dp, value)
                },
            )

            slider(
                value = uiStore::homeWallpaperDim,
                range = 0..80,
                icon = R.drawable.ic_baseline_brightness_4,
                title = R.string.home_wallpaper_dim,
                summaryFormatter = { value ->
                    context.getString(R.string.format_slider_percent, value)
                },
            )

            slider(
                value = uiStore::homeCardAlphaLight,
                range = 30..100,
                icon = R.drawable.ic_fluid_palette,
                title = R.string.home_card_alpha_light,
                summaryFormatter = { value ->
                    context.getString(R.string.format_slider_percent, value)
                },
            )

            slider(
                value = uiStore::homeCardAlphaDark,
                range = 30..100,
                icon = R.drawable.ic_fluid_palette,
                title = R.string.home_card_alpha_dark,
                summaryFormatter = { value ->
                    context.getString(R.string.format_slider_percent, value)
                },
            )

            // ===================== 主页卡片 =====================
            category(R.string.dashboard_cards)

            clickable(
                title = R.string.home_card_order,
                icon = R.drawable.ic_dashboard_drag,
                summary = R.string.home_card_order_summary,
            ) {
                clicked {
                    showCardOrderDialog(
                        context,
                        HomeCard.parse(uiStore.homeCardOrder),
                    ) { order ->
                        uiStore.homeCardOrder = HomeCard.encode(order)
                    }
                }
            }

            switch(
                value = uiStore::homeShowNode,
                icon = R.drawable.ic_dashboard_node,
                title = R.string.home_show_node,
                summary = R.string.home_show_summary,
            )

            switch(
                value = uiStore::homeShowSpeed,
                icon = R.drawable.ic_dashboard_speed,
                title = R.string.home_show_speed,
                summary = R.string.home_show_summary,
            )

            switch(
                value = uiStore::homeShowModeTraffic,
                icon = R.drawable.ic_dashboard_route,
                title = R.string.home_show_mode_traffic,
                summary = R.string.home_show_summary,
            )

            switch(
                value = uiStore::homeShowSubscription,
                icon = R.drawable.ic_dashboard_subscription,
                title = R.string.home_show_subscription,
                summary = R.string.home_show_summary,
            )

            switch(
                value = uiStore::homeShowIp,
                icon = R.drawable.ic_dashboard_ip,
                title = R.string.home_show_ip,
                summary = R.string.home_show_summary,
            )

            switch(
                value = uiStore::homeShowLatency,
                icon = R.drawable.ic_dashboard_globe,
                title = R.string.home_show_latency,
                summary = R.string.home_show_summary,
            )
        }

        binding.content.addView(screen.root)
    }
}
