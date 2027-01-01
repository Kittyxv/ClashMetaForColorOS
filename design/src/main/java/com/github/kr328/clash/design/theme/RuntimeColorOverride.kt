package com.github.kr328.clash.design.theme

import android.content.Context
import android.content.res.loader.ResourcesLoader
import android.os.Build

/**
 * 运行时覆盖颜色资源（API 30+）。
 *
 * 复用 Material 组件库内部的颜色资源表生成器（ColorResourcesLoaderCreator）：
 * 它把「资源 ID -> ARGB」写成一张很小的二进制资源表，再通过 ResourcesLoader 挂到当前 Resources 上。
 * 「自定义主题色」的叠层样式引用固定的 @color/fluid_accent_custom_*，这里把它们的值替换成用户选择的颜色，
 * 其余界面照常从主题属性取色。
 */
object RuntimeColorOverride {
    private const val CREATOR_CLASS = "com.google.android.material.color.ColorResourcesLoaderCreator"

    fun createLoader(context: Context, colors: Map<Int, Int>): ResourcesLoader? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (colors.isEmpty()) return null

        return try {
            val method = Class.forName(CREATOR_CLASS)
                .getDeclaredMethod("create", Context::class.java, Map::class.java)

            method.isAccessible = true

            method.invoke(null, context, colors) as? ResourcesLoader
        } catch (_: Throwable) {
            null
        }
    }
}
