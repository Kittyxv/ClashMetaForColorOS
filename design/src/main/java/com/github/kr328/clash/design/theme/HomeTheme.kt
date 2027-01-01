package com.github.kr328.clash.design.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import com.github.kr328.clash.design.model.DarkMode
import com.github.kr328.clash.design.store.UiStore
import java.io.File

/** 主页外观（壁纸、透明度、AMOLED）相关的小工具 */
object HomeTheme {
    fun wallpaperFile(context: Context): File = File(context.filesDir, "theme/wallpaper")

    fun hasWallpaper(context: Context): Boolean {
        val file = wallpaperFile(context)

        return file.isFile && file.length() > 0L
    }

    /** 当前实际生效的是否为深色主题（与 BaseActivity 的判定一致，不依赖系统的 uiMode 资源限定符） */
    fun isNight(context: Context): Boolean {
        return when (UiStore(context).darkMode) {
            DarkMode.Auto -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
            DarkMode.ForceLight -> false
            DarkMode.ForceDark -> true
        }
    }

    fun formatHex(color: Int): String = String.format("#%06X", 0xFFFFFF and color)

    /** 自定义颜色支持才在 Android 11+ 提供（ResourcesLoader） */
    val customAccentSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
}
