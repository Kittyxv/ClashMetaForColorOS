package com.github.kr328.clash.design.theme

import android.app.Activity
import android.os.Build
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import com.github.kr328.clash.design.R

/**
 * 主题色预设。
 *
 * 每个预设对应一对 XML 主题叠加层（浅色 / 深色，见 `values/themes.xml`），
 * 覆盖 colorPrimary、colorAccent、colorControlActivated 等属性，原版界面随之取色。
 */
enum class AccentColor(
    @StringRes val labelRes: Int,
    @StyleRes private val overlayLight: Int?,
    @StyleRes private val overlayDark: Int?,
) {
    /** 原版配色：不叠加任何样式，保持上游的 #1e4376 / #1976d2 */
    Default(R.string.accent_default, null, null),

    /** 跟随壁纸：Android 12+ 取系统动态配色（`values-v31/themes.xml`） */
    System(R.string.accent_follow_wallpaper, R.style.FluidAccentOverlaySystemLight, R.style.FluidAccentOverlaySystemDark),

    /** 自定义：浅色 / 深色各一个颜色，由 RuntimeColorOverride 覆盖 @color/fluid_accent_custom_* */
    Custom(R.string.accent_custom, R.style.FluidAccentOverlayCustomLight, R.style.FluidAccentOverlayCustomDark),

    Blue(R.string.accent_blue, R.style.FluidAccentOverlayBlueLight, R.style.FluidAccentOverlayBlueDark),
    Cyan(R.string.accent_cyan, R.style.FluidAccentOverlayCyanLight, R.style.FluidAccentOverlayCyanDark),
    Green(R.string.accent_green, R.style.FluidAccentOverlayGreenLight, R.style.FluidAccentOverlayGreenDark),
    Gold(R.string.accent_gold, R.style.FluidAccentOverlayGoldLight, R.style.FluidAccentOverlayGoldDark),
    Orange(R.string.accent_orange, R.style.FluidAccentOverlayOrangeLight, R.style.FluidAccentOverlayOrangeDark),
    Pink(R.string.accent_pink, R.style.FluidAccentOverlayPinkLight, R.style.FluidAccentOverlayPinkDark),
    Purple(R.string.accent_purple, R.style.FluidAccentOverlayPurpleLight, R.style.FluidAccentOverlayPurpleDark);

    /** 「跟随壁纸」依赖 Android 12+ 的系统动态取色，「自定义」依赖 Android 11+ 的 ResourcesLoader，低版本不提供 */
    val isAvailable: Boolean
        get() = when (this) {
            System -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            Custom -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
            else -> true
        }

    /** 在已应用明暗主题的 Activity 上叠加主题色；「原版」不做任何改动 */
    fun applyTo(activity: Activity, dark: Boolean) {
        val overlay = (if (dark) overlayDark else overlayLight) ?: return

        activity.theme.applyStyle(overlay, true)
    }
}
