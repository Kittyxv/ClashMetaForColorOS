package com.github.kr328.clash.design.preference

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.LinearLayout.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
import com.github.kr328.clash.common.compat.getDrawableCompat
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.util.getPixels
import kotlinx.coroutines.CoroutineScope

interface PreferenceScreen : CoroutineScope {
    val context: Context
    val root: ViewGroup
}

fun CoroutineScope.preferenceScreen(
    context: Context,
    configure: PreferenceScreen.() -> Unit
): PreferenceScreen {
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL

        setPadding(0, 0, 0, context.getPixels(R.dimen.preference_group_margin_vertical))
    }

    val impl = GroupedPreferenceScreen(context, root, this)

    impl.configure()

    return impl
}

/** 设置项依次放进当前的圆角分组卡片；分类标题、提示之后会另起一张卡片 */
fun PreferenceScreen.addElement(preference: Preference) {
    val group = (this as? GroupedPreferenceScreen)?.currentGroup() ?: root

    group.addView(preference.view, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

/** 放在分组卡片之外的元素（分类标题、提示），同时结束当前分组 */
internal fun PreferenceScreen.addStandalone(view: View) {
    (this as? GroupedPreferenceScreen)?.closeGroup()

    root.addView(view, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
}

// ColorOS 式设置页：每个分类下的设置项收进一张圆角卡片，项与项之间是与标题文字对齐的分隔线
private class GroupedPreferenceScreen(
    override val context: Context,
    override val root: ViewGroup,
    scope: CoroutineScope,
) : PreferenceScreen, CoroutineScope by scope {
    private var group: LinearLayout? = null

    fun closeGroup() {
        group = null
    }

    fun currentGroup(): ViewGroup {
        group?.let { return it }

        val horizontal = context.getPixels(R.dimen.preference_group_margin_horizontal)
        val vertical = context.getPixels(R.dimen.preference_group_margin_vertical)

        val created = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.getDrawableCompat(R.drawable.bg_preference_group)
            dividerDrawable = context.getDrawableCompat(R.drawable.bg_preference_divider)
            showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE

            // 设置项用的是直角水波纹，按卡片圆角裁掉
            clipToOutline = true
        }

        root.addView(created, LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(horizontal, vertical, horizontal, vertical)
        })

        group = created

        return created
    }
}
